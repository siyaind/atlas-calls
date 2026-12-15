package com.atlascalls.app
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import java.util.UUID
class NotificationTest{
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    @Test fun opensChooser(){
        ui.onNodeWithText("Connect").performClick()
        ui.onNodeWithText("Android wallet").assertIsDisplayed()
        ui.onNodeWithText("Seeker wallet").assertIsDisplayed()
    }
    @Test fun inboxLifecycle(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val id=UUID.randomUUID().toString()
        val event=notice(id,"call","Review test","Ready")
        fun count()=Inbox.rows(c).count{it.text("id")==id}
        Inbox.accept(c,listOf(event,event),true)
        assertEquals(1,count())
        ui.onNodeWithText("Alerts",ignoreCase=true).performClick()
        ui.onNodeWithText("Review test").assertIsDisplayed()
        Inbox.update(c,id)
        assertTrue(Inbox.rows(c).single{it.text("id")==id}.optBoolean("read"))
        Inbox.update(c,id,true)
        Inbox.accept(c,listOf(event),true)
        assertEquals(0,count())
        ui.onNodeWithText("Settings").performClick()
        ui.onNodeWithText("Phone notifications").assertIsDisplayed()
        ui.onNodeWithText("Price rules").performClick()
        ui.onNodeWithText("New alert").assertIsDisplayed()
    }
}
