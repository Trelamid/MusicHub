package com.musichub.recommendations

import org.json.JSONArray
import org.json.JSONObject

data class YouTubeProfile(val name: String?, val handle: String?, val email: String?) {
    override fun toString() = "YouTubeProfile"
}

private val emailPattern = Regex("""[^\s@]+@[^\s@]+\.[^\s@]+""")

private fun String?.accountEmail(): String? = this?.takeIf { it.length <= 254 && emailPattern.matches(it) }
private fun String?.channelHandle(): String? = this?.takeIf {
    it.startsWith("@") && it.length in 2..100 && it.none(Char::isWhitespace) && '@' !in it.drop(1)
}

private fun JSONObject.accountText(key: String): String? {
    val value = opt(key)
    val text = when (value) {
        is String -> value
        is JSONObject -> {
            val runs = value.optJSONArray("runs")
            if (runs == null) value.optString("simpleText") else buildString {
                for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }
        else -> null
    }
    return text?.trim()?.takeIf { it.isNotEmpty() && it.length <= 256 && it.none(Char::isISOControl) }
}

private fun nodes(value: Any?, key: String): Sequence<JSONObject> = sequence {
    when (value) {
        is JSONObject -> {
            val match = value.optJSONObject(key)
            if (match != null) yield(match)
            for (name in value.keys()) yieldAll(nodes(value.opt(name), key))
        }
        is JSONArray -> for (i in 0 until value.length()) yieldAll(nodes(value.opt(i), key))
    }
}

internal fun parseAccountMenu(data: JSONObject): YouTubeProfile? {
    if (data.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")
            ?.opt("loggedOut") == true) return null
    val active = nodes(data, "activeAccountHeaderRenderer").firstOrNull() ?: return null
    val email = active.accountText("email").accountEmail()
    val handle = active.accountText("channelHandle").channelHandle()
        ?: active.accountText("email").channelHandle()
    val name = active.accountText("accountName")
    return YouTubeProfile(name, handle, email).takeIf { it.name != null || it.handle != null || it.email != null }
}

/** The selected channel and Google account must come from the same account section. */
internal fun parseSelectedAccount(data: JSONObject): YouTubeProfile? {
    if (data.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")
            ?.opt("loggedOut") == true) return null
    val selected = nodes(data, "accountSectionListRenderer").flatMap { section ->
        val header = section.optJSONObject("header")?.optJSONObject("googleAccountHeaderRenderer")
        nodes(section.optJSONArray("contents"), "accountItem")
            .filter { it.opt("isSelected") == true && it.opt("isDisabled") != true }
            .map { item ->
                YouTubeProfile(item.accountText("accountName"),
                    item.accountText("channelHandle").channelHandle() ?: item.accountText("accountByline").channelHandle(),
                    header?.accountText("email").accountEmail() ?: item.accountText("email").accountEmail()
                        ?: item.accountText("accountByline").accountEmail())
            }
    }.toList()
    return selected.singleOrNull()
}

/** Reuse the read-only switcher request parameters provided by YouTube's own account menu. */
internal fun accountsListParameters(menu: JSONObject): JSONObject {
    val endpoint = nodes(menu, "getAccountsListEndpoint").firstOrNull() ?: return JSONObject()
    return JSONObject().apply {
        for (key in listOf("requestType", "callCircumstance", "channelSwitcherQuery", "obfuscatedSelectedGaiaId")) {
            val value = endpoint.opt(key)
            if (value is String && value.length <= 4096) put(key, value)
        }
    }
}
