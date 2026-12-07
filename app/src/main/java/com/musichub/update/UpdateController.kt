package com.musichub.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.musichub.BuildConfig
import com.musichub.core.ApkDelta
import com.musichub.core.MAX_UPDATE_BYTES
import com.musichub.core.UpdatePatch
import com.musichub.core.bestUpdatePatch
import com.musichub.core.updateSha256
import com.musichub.diagnostics.Diagnostics
import com.musichub.musicHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal enum class UpdateStage { IDLE, CHECKING, DOWNLOADING, APPLYING, READY, INSTALLING, CONFIRMATION }

internal data class UpdateUi(
    val stage: UpdateStage = UpdateStage.IDLE,
    val checked: Boolean = false,
    val release: ReleaseCatalog? = null,
    val patch: UpdatePatch? = null,
    val received: Long = 0,
    val total: Long = 0,
    val notice: String? = null,
    val failed: Boolean = false
)

private const val DAY = 24 * 60 * 60 * 1000L
private const val INSTALL_RESULT = "com.musichub.UPDATE_INSTALL_RESULT"

internal class UpdateController(context: Context, private val diagnostics: Diagnostics) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val github = GitHubUpdates()
    private val directory = File(app.cacheDir, "apk-update")
    private val apk = File(directory, "MusicHub.apk")
    private val delta = File(directory, "update.patch")
    private var job: Job? = null
    private var loaded = false
    private val _state = MutableStateFlow(UpdateUi())
    val state = _state.asStateFlow()
    private val _confirmation = MutableStateFlow<Intent?>(null)
    val confirmation = _confirmation.asStateFlow()

    private fun cached(): ReleaseDocuments? = prefs.getString("release", null)?.let {
        ReleaseDocuments(it, prefs.getString("metadata", null))
    }

    private fun remember(documents: ReleaseDocuments) {
        prefs.edit().putString("release", documents.release).putString("metadata", documents.metadata).apply()
    }

    fun check(force: Boolean = false) {
        if (_state.value.stage != UpdateStage.IDLE || job?.isActive == true) return
        val now = System.currentTimeMillis()
        val last = prefs.getLong("lastAttempt", 0)
        val due = last <= 0 || now < last || now - last >= DAY
        if (!force && !due && loaded) return
        loaded = true
        val online = force || due
        if (online) prefs.edit().putLong("lastAttempt", now).putBoolean("lastAttemptOk", false).apply()
        _state.value = _state.value.copy(stage = UpdateStage.CHECKING, notice = null, failed = false)
        job = scope.launch {
            try {
                var failed = !online && !prefs.getBoolean("lastAttemptOk", false)
                val result = withContext(Dispatchers.IO) {
                    val oldSession = prefs.getInt("installSession", -1)
                    if (oldSession >= 0) {
                        runCatching { app.packageManager.packageInstaller.abandonSession(oldSession) }
                        prefs.edit().remove("installSession").apply()
                    }
                    var documents = cached()
                    if (online) {
                        try {
                            val fresh = github.latest(BuildConfig.VERSION_NAME)
                            // Validate before caching; a malformed response cannot erase the last good result.
                            parseRelease(fresh, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
                            remember(fresh)
                            prefs.edit().putBoolean("lastAttemptOk", true).apply()
                            documents = fresh
                        } catch (error: CancellationException) { throw error }
                        catch (_: Exception) { failed = true }
                    }
                    val release = documents?.let {
                        parseRelease(it, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
                    }
                    val patch = release?.let(::choosePatch)
                    val ready = if (release != null && apk.isFile) {
                        runCatching { verifyApk(release, apk) }.isSuccess
                    } else false
                    if (!ready) apk.delete()
                    delta.delete()
                    UpdateUi(stage = if (ready) UpdateStage.READY else UpdateStage.IDLE,
                        checked = documents != null, release = release, patch = patch,
                        notice = if (failed || documents == null) "Не удалось проверить обновления. Повторите проверку вручную." else null,
                        failed = failed || documents == null)
                }
                _state.value = result
                diagnostics.log("update.check", mapOf("available" to if (result.release != null) 1L else 0L,
                    "failed" to if (result.failed) 1L else 0L))
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                _state.value = _state.value.copy(stage = UpdateStage.IDLE, failed = true,
                    notice = "Не удалось проверить обновления.")
                diagnostics.log("update.check.failed")
            }
        }
    }

    private fun choosePatch(release: ReleaseCatalog): UpdatePatch? {
        if (release.patches.none { it.fromVersion == BuildConfig.VERSION_NAME } ||
            !app.applicationInfo.splitSourceDirs.isNullOrEmpty()) return null
        val base = File(app.applicationInfo.sourceDir)
        if (base.length() !in 1..MAX_UPDATE_BYTES) return null
        if (release.patches.none { it.fromSize == base.length() }) return null
        return runCatching { bestUpdatePatch(release.patches, BuildConfig.VERSION_NAME, base.length(),
            updateSha256(base), release.apk.size) }.getOrNull()
    }

    fun download(full: Boolean = false) {
        val current = _state.value
        val release = current.release ?: return
        if (current.stage != UpdateStage.IDLE || job?.isActive == true) return
        val patch = current.patch.takeUnless { full }
        val asset = patch?.asset ?: release.apk
        _state.value = current.copy(stage = UpdateStage.DOWNLOADING, received = 0,
            total = asset.size, notice = null, failed = false)
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    require(directory.isDirectory || directory.mkdirs())
                    apk.delete()
                    delta.delete()
                    github.download(release.version, asset, if (patch == null) apk else delta) { bytes ->
                        _state.update { it.copy(received = bytes) }
                    }
                    if (patch != null) {
                        _state.update { it.copy(stage = UpdateStage.APPLYING) }
                        val base = File(app.applicationInfo.sourceDir)
                        require(base.length() == patch.fromSize && updateSha256(base) == patch.fromSha256)
                        val active = coroutineContext
                        ApkDelta.apply(base, delta, apk, release.apk.size) { active.ensureActive() }
                    }
                    verifyApk(release, apk)
                }
                _state.update { it.copy(stage = UpdateStage.READY, notice = null, failed = false) }
                diagnostics.log("update.download.verified", mapOf("patch" to if (patch != null) 1L else 0L))
            } catch (error: CancellationException) {
                apk.delete()
                _state.update { it.copy(stage = UpdateStage.IDLE, received = 0, notice = "Загрузка отменена.") }
                throw error
            } catch (_: Exception) {
                apk.delete()
                _state.update { it.copy(stage = UpdateStage.IDLE, patch = if (patch != null) null else it.patch,
                    received = 0, failed = true,
                    notice = if (patch != null) "Не удалось применить патч. Скачайте полный APK."
                        else "Не удалось загрузить или проверить APK. Повторите попытку.") }
                diagnostics.log("update.download.failed", mapOf("patch" to if (patch != null) 1L else 0L))
            } finally {
                delta.delete()
            }
        }
    }

    fun cancelDownload() {
        if (_state.value.stage in setOf(UpdateStage.DOWNLOADING, UpdateStage.APPLYING)) job?.cancel()
    }

    @Suppress("DEPRECATION")
    private fun signingHashes(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
        }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    /** Android additionally validates the APK's cryptographic signature at installation. */
    @Suppress("DEPRECATION")
    private fun verifyApk(release: ReleaseCatalog, file: File) {
        require(release.apk.matches(file))
        val pm = app.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(app.packageName, flags)
        val candidate = requireNotNull(pm.getPackageArchiveInfo(file.absolutePath, flags))
        require(candidate.packageName == installed.packageName && candidate.versionName == release.version)
        require(versionCode(candidate) > versionCode(installed))
        require(release.versionCode == null || release.versionCode == versionCode(candidate))
        val existing = signingHashes(installed)
        val proposed = signingHashes(candidate)
        require(existing.isNotEmpty() && existing == proposed)
        require(release.signerSha256 == null || proposed == setOf(release.signerSha256))
    }

    fun install(context: Context) {
        val release = _state.value.release ?: return
        if (_state.value.stage != UpdateStage.READY || job?.isActive == true) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(notice = "Разрешите установку из MusicHub и нажмите «Установить» ещё раз.") }
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.fromParts("package", app.packageName, null)))
            } catch (_: Exception) {
                _state.update { it.copy(failed = true, notice = "Разрешите установку из MusicHub в настройках Android.") }
            }
            return
        }
        _state.update { it.copy(stage = UpdateStage.INSTALLING, notice = null, failed = false) }
        job = scope.launch {
            var verified = false
            try {
                withContext(Dispatchers.IO) {
                    verifyApk(release, apk)
                    verified = true
                    val installer = app.packageManager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(app.packageName)
                        setSize(apk.length())
                        if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                    }
                    val id = installer.createSession(params)
                    try {
                        require(prefs.edit().putInt("installSession", id).commit())
                        installer.openSession(id).use { session ->
                            session.openWrite("base.apk", 0, apk.length()).use { output ->
                                apk.inputStream().buffered().use { input -> input.copyTo(output, 64 * 1024) }
                                session.fsync(output)
                            }
                            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                            val result = PendingIntent.getBroadcast(app, id,
                                Intent(app, UpdateInstallReceiver::class.java).setAction(INSTALL_RESULT), flags)
                            session.commit(result.intentSender)
                        }
                    } catch (error: Exception) {
                        runCatching { installer.abandonSession(id) }
                        prefs.edit().remove("installSession").apply()
                        throw error
                    }
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                if (!verified) apk.delete()
                _state.update { it.copy(stage = if (verified) UpdateStage.READY else UpdateStage.IDLE,
                    failed = true, notice = if (verified) "Не удалось запустить установку."
                        else "APK отсутствует или не прошёл повторную проверку. Скачайте обновление заново.") }
                diagnostics.log("update.install.failed")
            }
        }
    }

    fun cancelInstall() {
        if (_state.value.stage !in setOf(UpdateStage.INSTALLING, UpdateStage.CONFIRMATION) || job?.isActive == true) return
        val id = prefs.getInt("installSession", -1)
        if (id >= 0) {
            try {
                app.packageManager.packageInstaller.abandonSession(id)
            } catch (_: Exception) {
                _state.update { it.copy(notice = "Установка уже обрабатывается Android.", failed = true) }
                return
            }
        }
        prefs.edit().remove("installSession").apply()
        _confirmation.value = null
        _state.update { it.copy(stage = if (it.release != null && apk.isFile) UpdateStage.READY else UpdateStage.IDLE,
            notice = "Установка отменена.", failed = false) }
    }

    @Suppress("DEPRECATION")
    fun installResult(intent: Intent) {
        if (intent.action != INSTALL_RESULT) return
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (session < 0 || session != prefs.getInt("installSession", -1)) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val action = if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (action != null) {
                _state.update { it.copy(stage = UpdateStage.CONFIRMATION) }
                _confirmation.value = action
                return
            }
            runCatching { app.packageManager.packageInstaller.abandonSession(session) }
        }
        prefs.edit().remove("installSession").apply()
        _confirmation.value = null
        diagnostics.log("update.install.result", mapOf("status" to status.toLong()))
        if (status == PackageInstaller.STATUS_SUCCESS) {
            apk.delete()
            prefs.edit().remove("release").remove("metadata").remove("lastAttempt").remove("lastAttemptOk").apply()
            _state.value = UpdateUi(checked = true, notice = "Обновление установлено.")
        } else {
            _state.update { it.copy(stage = if (it.release != null && apk.isFile) UpdateStage.READY else UpdateStage.IDLE,
                failed = true, notice = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "Установка отменена."
                    else "Android не установил обновление (код $status).") }
        }
    }

    fun confirm(context: Context) {
        val action = _confirmation.value ?: return
        try {
            context.startActivity(action)
            _confirmation.value = null
            _state.update { it.copy(stage = UpdateStage.INSTALLING) }
        } catch (_: Exception) {
            _state.update { it.copy(notice = "Не удалось открыть подтверждение Android. Повторите попытку.", failed = true) }
        }
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.musicHub.updates.installResult(intent)
    }
}
