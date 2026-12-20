package io.github.kuddev.pebrel.mobile.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.R
import io.github.kuddev.pebrel.mobile.connection.ConversationMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w360dp-h800dp")
class ConversationTimelineTest {
    @get:Rule val compose = createComposeRule()
    private val style = ChatMarkdownStyle(Color.Blue, Color.LightGray, FontFamily.Monospace, "Image")

    private fun message(id: String, role: String, text: String, name: String? = null, detail: String? = null,
                        complete: Boolean = true, error: Boolean = false) =
        ConversationMessage(id, role, text, name, detail, complete, false, error)

    @Test fun asyncQuestionRetainsOptionsAfterPublicationAndFolding() {
        val title = "在手机竖屏上打开 Codex 的这道问题后，哪一部分最影响你看清内容？"
        val option = "长选项没有正常换行，右侧的文字被截断了"
        val call = message("q", "tool", """{"questions":[{"title":"$title","options":["$option","$option"]}]}""",
            "request_user_input_async", """{"accepted":true}""")
        val builder = ConversationTimelineBuilder(style)
        val rows = builder.build(listOf(message("u","user","ask"), call,
            message("t","assistant","$title\n- $option\n- $option"), message("c","tool","pwd","exec"),
            message("m","assistant","more work")), "running", kind = "codex")
        val question = groupPiProcesses(rows, "running").filterIsInstance<ChatItem.Question>().single()
        assertFalse(question.answered)
        assertEquals(4, rows.size)
        assertNull(codexQuestion(call.copy(truncated = true)))
        assertNull(codexQuestion(call.copy(name = "other")))
        assertNull(codexQuestion(call.copy(text = "{}")))
        var opened = false
        compose.setContent { MaterialTheme { AskedQuestionCard(question, { opened = true }, false) } }
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.onAllNodesWithText(option).assertCountEquals(2)
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.codex_check_terminal)).performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun filePathPreservesDraftAndChecksUtf8Budget() {
        assertEquals("看一下 \"C:/folder name/1.png\" ", appendFilePath("看一下", "C:/folder name/1.png"))
        assertNull(appendFilePath("字".repeat(3000), "image.jpg"))
    }

    @Test fun eachTurnClosesWithTheFilesItEdited() {
        fun edit(id: String, input: String) = toolItem(
            message(id, "tool", input, "Edit", detail = """{"success":true}"""), "idle")
        val user = ChatItem.User("u", "go", parseChatMarkdown("go", style), false)
        val items = withChanges(listOf(edit("1", """{"file_path":"/a/b.kt"}"""), edit("2", """{"file_path":"/a/b.kt"}"""), user,
            edit("3", """{"file_path":"/a/c.kt"}""")))
        assertEquals(listOf(listOf("/a/b.kt"), listOf("/a/c.kt")), items.filterIsInstance<ChatItem.Changes>().map { it.files })
        assertTrue(items[2] is ChatItem.Changes)
        assertTrue(items.last() is ChatItem.Changes)
    }

    @Test fun changeCardsUseFullPathsFromCompletedSuccessfulEditsOnly() {
        val builder = ConversationTimelineBuilder(style)
        val longPath = "src/very long ${"segment/".repeat(25)}same, name.kt"
        val messages = listOf(
            message("u", "user", "Change the files"),
            message("1", "tool", """{"file_path":"$longPath"}""", "Edit", "The file $longPath has been updated."),
            message("2", "tool", """{"file_path":"src/other/same, name.kt"}""", "Edit", """{"success":true}"""),
            message("3", "tool", """{"file_path":"failed.kt"}""", "Edit", "Error: no match", error = true),
            message("4", "tool", """{"file_path":"pending.kt"}""", "Edit", "Successfully edited pending.kt", complete = false),
            message("5", "tool", """{"command":"echo data > shell.kt"}""", "Bash"),
            message("6", "tool", """{"unrelated":"unsupported.kt"}""", "Write", "Successfully wrote to unsupported.kt"),
            message("7", "tool", """{"file_path":"missing.kt"}""", "Edit"),
            message("8", "tool", """{"file_path":"unknown.kt"}""", "Write", "File locked"),
            message("a", "assistant", "Finished"),
        )
        assertEquals(listOf(longPath, "src/other/same, name.kt"),
            builder.build(messages, "finished").filterIsInstance<ChatItem.Changes>().single().files)
        assertTrue(builder.build(messages, "running").none { it is ChatItem.Changes })
        val previous = builder.build(messages + message("u2", "user", "Next turn"), "running")
        assertEquals(1, previous.filterIsInstance<ChatItem.Changes>().size)
    }

    @Test fun selectingAChangedFileShowsRecordedEdits() {
        val messages = listOf(
            message("u", "user", "Change A"),
            message("1", "tool", """{"file_path":"src/A.kt","old_string":"before","new_string":"middle"}""", "Edit",
                "The file src/A.kt has been updated."),
            message("2", "tool", """{"path":"src/A.kt","oldText":"middle","newText":"after"}""", "edit",
                "Successfully replaced 1 block(s) in src/A.kt."),
            message("a", "assistant", "Done"),
        )
        val items = ConversationTimelineBuilder(style).build(messages, "finished")
        compose.setContent {
            MaterialTheme {
                ChatTimeline(items, false, "", "Codex", rememberLazyListState(), PaddingValues(), false, false, {},
                    ChatActions(rememberReaderClipboard("test") {}, {}, {}), Modifier.fillMaxSize())
            }
        }
        compose.onNodeWithTag("conversation-timeline").performScrollToIndex(items.lastIndex)
        compose.onNode(hasText("src/A.kt") and hasAnyAncestor(hasTestTag("chat-row:${items.last().key}"))).performClick()
        compose.onNodeWithText("before").assertIsDisplayed()
        compose.onNodeWithTag("recorded-edits").performScrollToNode(hasText("after"))
        compose.onNodeWithText("after").assertIsDisplayed()
    }

    @Test fun patchPreviewKeepsOperationsSeparateAndFlagsMissingHistory() {
        val patch = """
            *** Begin Patch
            *** Update File: old path.kt
            *** Move to: new path, 1.kt
            @@
            -old
            +new
            *** Delete File: removed.kt
            *** End Patch
        """.trimIndent()
        val rejected = patch.replace("old path.kt", "failed.kt").replace("new path, 1.kt", "never moved.kt")
        val records = listOf(
            message("1", "tool", patch, "apply_patch", detail = "Exit code: 0"),
            message("2", "tool", rejected, "apply_patch", detail = "Exit code: 1"),
            message("a", "assistant", "Done"),
        )
        val change = ConversationTimelineBuilder(style).build(records, "finished", historyIncomplete = true)
            .filterIsInstance<ChatItem.Changes>().single()
        assertTrue(change.incomplete)
        assertEquals(listOf("new path, 1.kt", "removed.kt"), change.files)
        val move = change.edits.getValue("new path, 1.kt").single()
        assertEquals(FileEditKind.Moved, move.kind)
        val content = (move.content as RecordedEditContent.Patch).text
        assertTrue(content.contains("*** Update File: old path.kt\n*** Move to: new path, 1.kt"))
        assertTrue(content.contains("-old\n+new"))
        assertFalse(content.contains("removed.kt"))
        assertEquals(FileEditKind.Deleted, change.edits.getValue("removed.kt").single().kind)
    }

    @Test fun claudeAndCodexToolNamesShareKinds() {
        assertEquals(ToolKind.Shell, toolKind("Bash"))
        assertEquals(ToolKind.Shell, toolKind("exec_command"))
        assertEquals(ToolKind.Edit, toolKind("apply_patch"))
        assertEquals(ToolKind.Edit, toolKind("MultiEdit"))
        assertEquals(ToolKind.Read, toolKind("mcp__filesystem__read_file"))
        assertEquals(ToolKind.Question, toolKind("AskUserQuestion"))
        assertEquals(ToolKind.Other, toolKind(null))
        assertEquals("github · search_code", toolDisplayName("mcp__github__search_code"))
        assertEquals("Bash", toolDisplayName("Bash"))
    }

    @Test fun summariesComeFromTheCallsOwnArguments() {
        assertEquals("ls -la", toolSummary(ToolKind.Shell, """{"command": "ls -la\necho done"}"""))
        assertEquals("src/A.kt, B.kt", toolSummary(ToolKind.Edit, "*** Begin Patch\n*** Update File: src/A.kt\n*** Add File: B.kt\n"))
        assertEquals("TODO · src", toolSummary(ToolKind.Search, """{"pattern": "TODO", "path": "src"}"""))
        assertEquals("Fix the parser", toolSummary(ToolKind.Todo,
            """{"todos": [{"content": "Write tests", "status": "completed"}, {"content": "Fix the parser", "status": "in_progress"}]}"""))
        val long = toolSummary(ToolKind.Shell, """{"command": "${"x".repeat(400)}"}""")
        assertEquals(160, long.length)
        assertTrue(long.endsWith("…"))
        // Structured values without a known field are not guessed from.
        assertEquals("", toolSummary(ToolKind.Other, "[1, 2]"))
    }

    @Test fun structuredQuestionsKeepTheirOptions() {
        val questions = askedQuestions("""{"questions": [{"header": "Scope", "question": "Which files?", "multiSelect": true,
            "options": [{"label": "All", "description": "Every module"}, "Only UI", {"description": "no label"}]},
            {"question": "  "}]}""")
        assertEquals(listOf(AskedQuestion("Scope", "Which files?",
            listOf(AskedOption("All", "Every module"), AskedOption("Only UI", "")), true)), questions)
        assertNull(askedQuestions("not json"))
        assertNull(askedQuestions("""{"questions": []}"""))
        val open = toolItem(message("q", "tool", """{"questions": [{"question": "Ship it?", "options": ["Yes", "No"]}]}""",
            "AskUserQuestion", complete = false), "waiting_input")
        assertEquals(ChatItem.Question("q", listOf(AskedQuestion("", "Ship it?",
            listOf(AskedOption("Yes", ""), AskedOption("No", "")), false)), answered = false), open)
        // Arguments in another shape stay an ordinary tool row instead of disappearing.
        assertTrue(toolItem(message("q2", "tool", "plain", "AskUserQuestion"), "idle") is ChatItem.Tool)
    }

    @Test fun turnsAndToolStatesFollowTheTranscript() {
        val items = ConversationTimelineBuilder(style).build(listOf(
            message("u1", "user", "Run the tests"),
            message("a1", "assistant", "Running them now."),
            message("t1", "tool", """{"command": "gradle test"}""", "Bash", "BUILD FAILED", error = true),
            message("t2", "tool", """{"command": "gradle test"}""", "Bash", "ok"),
            message("a2", "assistant", "Fixed."),
            message("t3", "tool", """{"command": "sleep 1"}""", "Bash", complete = false),
        ), "running")
        assertTrue((items[1] as ChatItem.Assistant).startsTurn)
        assertFalse((items[4] as ChatItem.Assistant).startsTurn)
        assertEquals(listOf(ToolState.Failed, ToolState.Done, ToolState.Running), items.filterIsInstance<ChatItem.Tool>().map { it.state })
        assertFalse("a running call shows its own progress", showsWorking(items, "running"))
        assertTrue(showsWorking(items.dropLast(1), "running"))
        assertFalse(showsWorking(items.dropLast(1), "idle"))
        val unfinished = message("t4", "tool", "{}", "Bash", complete = false)
        assertEquals(ToolState.Waiting, (toolItem(unfinished, "waiting_input") as ChatItem.Tool).state)
        assertEquals(ToolState.Pending, (toolItem(unfinished, "idle") as ChatItem.Tool).state)
    }

    @Test fun unchangedMessagesKeepTheirParsedDocument() {
        val builder = ConversationTimelineBuilder(style)
        val first = builder.build(listOf(message("u1", "user", "Hello"), message("a1", "assistant", "Partial")), "running")
        val second = builder.build(listOf(message("u1", "user", "Hello"), message("a1", "assistant", "Partial answer")), "running")
        assertSame((first[0] as ChatItem.User).document, (second[0] as ChatItem.User).document)
        assertNotSame((first[1] as ChatItem.Assistant).document, (second[1] as ChatItem.Assistant).document)
    }

    @Test fun markdownKeepsStructureAndTexSource() {
        val plain = parseChatMarkdown("# Plan\n\n- [x] parse\n- [ ] render\n\n| a | b |\n|:--|--:|\n| 1 | 2 |\n\n```kotlin\nval x = 1\n```", style)
        assertFalse(plain.rich)
        val heading = plain.blocks[0] as ChatBlock.Heading
        assertEquals(1 to "Plan", heading.level to heading.text.text)
        assertEquals(listOf(true, false), (plain.blocks[1] as ChatBlock.Items).items.map { it.checked })
        val table = plain.blocks[2] as ChatBlock.Table
        assertEquals(listOf(TextAlign.Start, TextAlign.End), table.alignments)
        assertEquals(listOf("1", "2"), table.rows.single().map { it.text })
        assertEquals(ChatBlock.Code("kotlin", "val x = 1"), plain.blocks[3])

        val math = parseChatMarkdown("Energy \$e_k = m_1\$ here.\n\n\$\$\n\\frac{a}{b}\n\$\$", style)
        assertTrue(math.rich)
        // Underscores inside TeX are not read as Markdown emphasis.
        assertEquals("Energy e_k = m_1 here.", (math.blocks[0] as ChatBlock.Paragraph).text.text)
        assertEquals(ChatBlock.Math("\\frac{a}{b}"), math.blocks[1])
    }

    @Test fun piThinkingStartsCollapsedAndCanBeExpandedAndCollapsedAgain() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = ConversationTimelineBuilder(style).build(listOf(
            message("thought", "thinking", "Reported reasoning from Pi"),
            message("answer", "assistant", "The answer"),
        ), "finished")
        assertTrue(items[0] is ChatItem.Thinking)
        assertTrue(items[1] is ChatItem.Assistant)
        compose.setContent {
            MaterialTheme {
                val clipboard = rememberReaderClipboard("test") {}
                ChatTimeline(items, false, "", "Pi", rememberLazyListState(), PaddingValues(), hasOlder = false,
                    olderEnabled = false, onOlder = {}, actions = ChatActions(clipboard, {}, {}), modifier = Modifier.fillMaxSize())
            }
        }
        compose.onNodeWithText("The answer").assertIsDisplayed()
        compose.onAllNodesWithText("Reported reasoning from Pi").assertCountEquals(0)
        compose.onNodeWithText(context.getString(R.string.chat_thinking_show)).performClick()
        compose.onNodeWithText("Reported reasoning from Pi").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.chat_thinking_hide)).performClick()
        compose.onAllNodesWithText("Reported reasoning from Pi").assertCountEquals(0)
    }

    @Test fun piBlankBlocksDoNotSeparateToolsOrCreateExtraTurnLabels() {
        val messages = listOf(message("t1", "tool", "{}", "bash"), message("blank1", "assistant", "\n\n"),
            message("blank2", "thinking", "  "), message("a1", "assistant", "Result"),
            message("t2", "tool", "", "bash", "Output"))
        val builder = ConversationTimelineBuilder(style)
        val compact = builder.build(messages, "finished", omitBlankRows = true)
        assertEquals(listOf("t1", "a1", "t2"), compact.map { it.key })
        assertFalse((compact[1] as ChatItem.Assistant).startsTurn)
        assertEquals(5, builder.build(messages, "finished").size)
    }

    @Test fun piToolThinkingGapsStayCompactWhenExpandedAndCollapsed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = ConversationTimelineBuilder(style).build(listOf(
            message("before", "tool", "{}", "bash"),
            message("thought", "thinking", "\n\nReported reasoning\n\n"),
            message("after", "tool", "{}", "bash"),
        ), "finished", omitBlankRows = true)
        compose.setContent {
            MaterialTheme {
                ChatTimeline(items, false, "", "Pi", rememberLazyListState(), PaddingValues(), false, false, {},
                    ChatActions(rememberReaderClipboard("test") {}, {}, {}), Modifier.fillMaxSize(), compact = true)
            }
        }
        fun checkGaps() {
            val before = compose.onNodeWithTag("chat-row:before").fetchSemanticsNode().boundsInRoot
            val thought = compose.onNodeWithTag("chat-row:thought").fetchSemanticsNode().boundsInRoot
            val after = compose.onNodeWithTag("chat-row:after").fetchSemanticsNode().boundsInRoot
            assertEquals(6f * compose.density.density, thought.top - before.bottom, 1f)
            assertEquals(6f * compose.density.density, after.top - thought.bottom, 1f)
        }
        checkGaps()
        compose.onNodeWithText(context.getString(R.string.chat_thinking_show)).performClick()
        compose.onNodeWithText("Reported reasoning").assertIsDisplayed()
        compose.onAllNodesWithText(context.getString(R.string.chat_thinking)).assertCountEquals(0)
        checkGaps()
        compose.onNodeWithText(context.getString(R.string.reader_copy)).performClick()
        assertEquals("\n\nReported reasoning\n\n", context.getSystemService(ClipboardManager::class.java)
            .primaryClip?.getItemAt(0)?.text?.toString())
        compose.onNodeWithText(context.getString(R.string.chat_thinking_hide)).performClick()
        checkGaps()
    }

    @Test fun toolCallsStartCollapsedAndCopyConfirmsThenRecovers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val items = ConversationTimelineBuilder(style).build(listOf(
            message("u1", "user", "Check the build"),
            message("a1", "assistant", "Run this:\n\n```sh\ngradle check\n```"),
            message("t1", "tool", """{"command": "gradle test"}""", "Bash", "BUILD SUCCESSFUL"),
        ), "idle")
        compose.setContent {
            MaterialTheme {
                val clipboard = rememberReaderClipboard("test") {}
                ChatTimeline(items, false, "", "Codex", rememberLazyListState(), PaddingValues(), hasOlder = false,
                    olderEnabled = false, onOlder = {}, actions = ChatActions(clipboard, {}, {}), modifier = Modifier.fillMaxSize())
            }
        }
        compose.onNodeWithText("Check the build").assertIsDisplayed()
        compose.onNodeWithText("Codex").assertIsDisplayed()
        compose.onAllNodesWithText("BUILD SUCCESSFUL").assertCountEquals(0)
        compose.onNodeWithText("Bash").performClick()
        compose.onNodeWithText("BUILD SUCCESSFUL").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.chat_tool_output)).assertIsDisplayed()

        val copied = context.getString(R.string.reader_copied)
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithText(context.getString(R.string.reader_copy))[0].performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(copied).assertIsDisplayed()
        assertEquals("gradle check", context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText(copied).assertIsDisplayed()
        compose.mainClock.advanceTimeBy(700)
        compose.onAllNodesWithText(copied).assertCountEquals(0)
    }
}
