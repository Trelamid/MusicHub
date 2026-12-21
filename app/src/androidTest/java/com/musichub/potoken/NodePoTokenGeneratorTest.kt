package com.musichub.potoken

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.musichub.core.PoTokenBinding
import com.musichub.core.PoTokenBindingKind
import com.musichub.core.PoTokenFailure
import com.musichub.core.PoTokenRequest
import com.musichub.core.PoTokenResult
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NodePoTokenGeneratorTest {
    @Test fun absentBundleReturnsTypedFailure() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val generator = NodePoTokenGenerator(context, bundleAsset = "potoken/not-installed-test.bundle.js")
        val result = generator.generate(PoTokenRequest("abcdefghijk",
            PoTokenBinding(PoTokenBindingKind.VISITOR_DATA, "test"), "test", null, "2.0.0", "0"))
        assertTrue(result is PoTokenResult.Failure && result.error is PoTokenFailure.RuntimeUnavailable)
    }
}
