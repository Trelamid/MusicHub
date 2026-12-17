package com.musichub.recommendations

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YouTubeProfileTest {
    @Test fun readsActiveAccountMenu() {
        val response = JSONObject("""
            {"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{
            "activeAccountHeaderRenderer":{"accountName":{"runs":[{"text":"Fixture User"}]},
            "channelHandle":{"simpleText":"@fixture"},"email":{"simpleText":"fixture@example.com"}}
            }}}}}]}
        """.trimIndent())
        assertEquals(YouTubeProfile("Fixture User", "@fixture", "fixture@example.com"), parseAccountMenu(response))
    }

    @Test fun readsEmailFromSelectedAccountSectionOnly() {
        val response = JSONObject("""
            {"responseContext":{"mainAppWebResponseContext":{"loggedOut":false}},
            "actions":[{"getMultiPageMenuAction":{"menu":{"multiPageMenuRenderer":{"sections":[
              {"accountSectionListRenderer":{"header":{"googleAccountHeaderRenderer":{"email":{"simpleText":"other@example.com"}}},
                "contents":[{"accountItemSectionRenderer":{"contents":[{"accountItem":{"accountName":{"simpleText":"Other"},"isSelected":false}}]}}]}},
              {"accountSectionListRenderer":{"header":{"googleAccountHeaderRenderer":{"email":{"simpleText":"selected@example.com"}}},
                "contents":[{"accountItemSectionRenderer":{"contents":[{"accountItem":{"accountName":{"simpleText":"Selected"},"accountByline":{"simpleText":"@selected"},"isSelected":true}}]}}]}}
            ]}}}}]}
        """.trimIndent())
        assertEquals(YouTubeProfile("Selected", "@selected", "selected@example.com"), parseSelectedAccount(response))
    }

    @Test fun ignoresAnonymousAndUnselectedAccounts() {
        val response = JSONObject("""{"responseContext":{"mainAppWebResponseContext":{"loggedOut":true}},
            "activeAccountHeaderRenderer":{"accountName":{"simpleText":"Fixture"}}}""")
        assertNull(parseAccountMenu(response))
        assertNull(parseSelectedAccount(JSONObject("""{"accountSectionListRenderer":{"contents":[
            {"accountItem":{"accountName":{"simpleText":"Other"},"isSelected":false}}
        ]}}""")))
        assertNull(parseAccountMenu(JSONObject("""{"accountName":{"simpleText":"Unrelated"}}""")))
    }

    @Test fun distinguishesHandleFromEmail() {
        val response = JSONObject("""{"activeAccountHeaderRenderer":{
            "accountName":{"simpleText":"Fixture"},"email":{"simpleText":"@fixture"}}}""")
        assertEquals(YouTubeProfile("Fixture", "@fixture", null), parseAccountMenu(response))
    }
}
