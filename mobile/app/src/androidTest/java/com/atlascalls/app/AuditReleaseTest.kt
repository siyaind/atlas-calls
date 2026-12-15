package com.atlascalls.app

import android.content.res.Configuration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class AuditReleaseTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()

    private fun back(){
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForIdle()
    }

    @Test fun financeTabsKeepEachResponseWithItsOwnLayout(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("auditLive")=="true")
        ui.onNodeWithText("Portfolio").performClick()
        ui.onNodeWithText("Risk & yield").performScrollTo().performClick()
        ui.waitUntil(45000){ui.onAllNodesWithText("Priced long positions",substring=true).fetchSemanticsNodes().isNotEmpty()}
        repeat(3){
            ui.onNodeWithText("Yield",useUnmergedTree=true).performClick()
            ui.onNodeWithText("Asset, protocol or chain").assertExists()
            ui.onNodeWithText("Exchanges",useUnmergedTree=true).performClick()
            ui.onNodeWithText("Risk",useUnmergedTree=true).performClick()
            ui.waitUntil(45000){ui.onAllNodesWithText("Priced long positions",substring=true).fetchSemanticsNodes().isNotEmpty()}
        }
    }

    @Test fun pickerBackAndRecreationKeepPaperDecision(){
        ui.onNodeWithText("Calls").performClick()
        ui.onNodeWithText("New call").performScrollTo().performClick()
        ui.onNodeWithText("4h").performScrollTo().performClick()
        ui.onNodeWithText("Fall in USD").performScrollTo().performClick()
        ui.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextReplacement("Synthetic source")
        ui.onAllNodes(hasSetTextAction())[1].performScrollTo().performTextReplacement("Review after close")
        ui.onNodeWithText("Solana  ▾",substring=true).performScrollTo().performClick()
        ui.onNodeWithText("Name, ticker or mint").assertExists()
        back()
        fun assertDraft(){
            ui.onNodeWithText("Name, ticker or mint").assertDoesNotExist()
            ui.onNodeWithText("Will SOL rise or fall in 4h?").assertExists()
            ui.onNodeWithText("4h").assertIsSelected()
            ui.onNodeWithText("Fall in USD").assertIsSelected()
            ui.onNodeWithText("USD").assertIsSelected()
            ui.onNodeWithText("Synthetic source").assertExists()
            ui.onNodeWithText("Review after close").assertExists()
        }
        assertDraft()
        ui.activityRule.scenario.recreate()
        assertDraft()
    }

    @Test fun appearanceUpdatesThePaletteAndFollowsTheSystem(){
        val prefs=ui.activity.getSharedPreferences("appearance",0)
        val before=prefs.getString("mode",null)
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Appearance").assertIsDisplayed()
        try{
            for(mode in listOf("Light","Dark","System")){
                ui.onNodeWithText(mode).performClick().assertIsSelected()
                ui.runOnIdle {
                    val night=ui.activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    val expected=mode=="Light"||(mode=="System"&&night!=Configuration.UI_MODE_NIGHT_YES)
                    assertEquals(mode,prefs.getString("mode",null))
                    assertEquals("Palette for "+mode,expected,lightPalette)
                }
            }
        }finally{
            ui.onNodeWithText(before?:"System").performClick()
            ui.waitForIdle()
            if(before==null)prefs.edit().remove("mode").apply()
        }
    }

    @Test fun askDraftOpensEditableAlertAndCancelDoesNotReopenIt(){
        // Seed only the query result. The real activity still owns navigation,
        // wallet launchers and the alert dialog. This test never saves a rule.
        val app=ui.runOnIdle {
            val field=MainActivity::class.java.getDeclaredField("atlas").apply{isAccessible=true}
            (field.get(ui.activity) as Atlas).also{
                it.discoveryState.alertDraft=AskAlertDraft(Solana,false,110.0)
                it.go("asset",Solana)
            }
        }
        ui.onNodeWithText("SOL price alert").assertIsDisplayed()
        ui.onNodeWithText("At or below").assertIsSelected()
        ui.onNodeWithText("110").assertExists()
        ui.runOnIdle { assertNull(app.discoveryState.alertDraft) }
        ui.onNodeWithText("At or above").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("110").assertDoesNotExist()
        ui.onNode(hasSetTextAction()).performTextReplacement("0")
        ui.onNodeWithText("Save alert").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("115.25")
        ui.onNodeWithText("115.25").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("SOL price alert").assertDoesNotExist()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Analysis").assertExists()
        ui.onNodeWithText("SOL price alert").assertDoesNotExist()
    }

    private fun leavePoolScreener(){
        ui.onNodeWithText("Megafilter").performClick()
        ui.onNodeWithText("Coins").assertIsSelected()
        ui.onNodeWithText("Pools").performClick().assertIsSelected()
        back()
    }

    @Test fun regularSearchClearsScreenerAndRetainsQueryOnReturn(){
        leavePoolScreener()
        ui.onNodeWithText("Search tokens, contracts & RWAs").performClick()
        ui.onNode(hasText("Search") and hasClickAction()).assertIsSelected()
        ui.onNode(hasSetTextAction()).performTextReplacement("PEPE")
        ui.onNodeWithText("Coins").performClick().assertIsSelected()
        ui.onNode(hasText("Search") and hasClickAction()).performClick().assertIsSelected()
        ui.onNode(hasSetTextAction() and hasText("PEPE")).assertExists()
        ui.onNodeWithText("Pool scanner").assertDoesNotExist()
    }

    @Test fun privateTextCanBeRedactedOrCancelledBeforeScan(){
        ui.onNodeWithText("Scan").performClick()
        ui.onNodeWithText("Paste").performClick()
        ui.onNodeWithText("Review before sending").assertIsDisplayed()
        ui.onNodeWithText("Send to Atlas").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("Synthetic private line\nPEPE")
        ui.onNode(hasSetTextAction()).performTextReplacement("PEPE")
        ui.onNodeWithText("Synthetic private line",substring=true).assertDoesNotExist()
        ui.onNodeWithText("Send to Atlas").assertIsEnabled()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Paste").performClick()
        ui.onNodeWithText("Send to Atlas").assertIsNotEnabled()
        ui.onNodeWithText("Cancel").performClick()
    }

    // The ambiguous-symbol fixture depends on the provider catalog. Only
    // opt in on a connected device with -e auditLive true.
    @Test fun liveAmbiguousTickerCompareAfterPoolsOpensExactSearch(){
        assumeTrue(InstrumentationRegistry.getArguments().getString("auditLive")=="true")
        leavePoolScreener()
        ui.onNodeWithText("Scan").performClick()
        ui.onNodeWithText("Paste").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("PEPE")
        ui.onNodeWithText("Send to Atlas").performClick()
        ui.waitUntil(timeoutMillis=30000L){
            ui.onAllNodesWithText("Compare ›").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onAllNodesWithText("Compare ›")[0].performScrollTo().performClick()
        ui.onNode(hasText("Search") and hasClickAction()).assertIsSelected()
        ui.onNode(hasSetTextAction() and hasText("PEPE")).assertExists()
        ui.onNodeWithText("Pool scanner").assertDoesNotExist()
    }
}
