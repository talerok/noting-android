package com.artem.noting

import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artem.noting.widget.NotesWidget
import com.artem.noting.domain.Body
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotebookTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun text(id: Int) = compose.activity.getString(id)
    private fun click(id: Int) = compose.onNodeWithText(text(id)).performClick()
    private fun action(id: Int) = compose.onNodeWithContentDescription(text(id)).performClick()
    private fun input(tag: String, value: String) = compose.onNodeWithTag(tag).performTextInput(value)
    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(8_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun androidProviderOpensSwiftEncryptedNoteWithUtf8Password() {
        val app = compose.activity.application as NotingApp
        val payload = Body.Protected(
            "1k9IaNWjy4ssL0hEhsa8tnI+gp4cIwSHtfifvK1SSgeC1hQ7luONZF77AWwX/M1mH/TO1pc=",
            "N2LuUPEmLcZ+J7yCRp/J5g==", "1k9IaNWjy4ssL0hE",
        )
        assertEquals("Привет / café 🦔", app.cipher.unlock("тест🔑".toCharArray(), payload).second)
    }

    @Test fun writeProtectUnlockAndDelete() {
        val title = "Test-" + System.nanoTime()
        val content = "Private text"
        val app = compose.activity.application as NotingApp
        action(R.string.new_note)
        input("title", title)
        input("body", content)
        action(R.string.pin)
        waitFor(hasText(text(R.string.saved)))
        action(R.string.set_password)
        input("password", "314159")
        input("confirmation", "314159")
        click(R.string.save)
        waitFor(hasText(text(R.string.unlock)))
        val notes = runBlocking { app.notes.visible.first() }
        val record = notes.single { it.title == title }
        assertTrue(record.pinned && record.locked && record.text.isEmpty())
        val headings = runBlocking { app.headings.first() }
        assertFalse(headings.any { it.id == record.id })
        compose.runOnIdle {
            val widget = NotesWidget.render(app, headings, 2).apply(app, FrameLayout(app))
            val rows = widget.findViewById<ViewGroup>(R.id.widget_rows)
            for (index in 0 until rows.childCount) {
                assertNotEquals(title, (rows.getChildAt(index) as TextView).text.toString())
            }
        }
        input("password", "incorrect")
        click(R.string.unlock)
        waitFor(hasText(text(R.string.wrong_password)))
        input("password", "314159")
        click(R.string.unlock)
        waitFor(hasTestTag("body"))
        compose.onNodeWithTag("body").assertTextContains(content)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor(hasText(text(R.string.unlock)))
        action(R.string.back)
        waitFor(hasText(title))
        compose.onNodeWithText(title).performClick()
        waitFor(hasText(text(R.string.unlock)))
        action(R.string.more)
        click(R.string.delete)
        click(R.string.delete)
        waitFor(hasContentDescription(text(R.string.new_note)))
        compose.onNodeWithText(title).assertDoesNotExist()
        val deleted = runBlocking { app.notes.find(record.id) }
        assertNotNull(deleted?.deletedAt)
        assertTrue(deleted!!.title.isEmpty())
    }
}
