package com.web4cause.offlineai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.Deflater

class CoreLogicTest {

    @Test
    fun smartRouter_skipsWebSearchOnCasualAndCreativeChat() {
        val casual = listOf("hi", "Hi!", "hii", "hello", "hey", "how are you?", "thanks", "ok", "tell me a joke", "write a poem about rain")
        for (prompt in casual) {
            val action = SmartRouter.route(prompt, userWebToggle = true)
            assertTrue("Expected RunLlm for '$prompt'", action is RouteAction.RunLlm)
            assertFalse("Expected no web search for '$prompt'", (action as RouteAction.RunLlm).autoWebSearch)
        }
    }

    @Test
    fun smartRouter_triggersWebSearchOnLiveQueries() {
        val live = listOf("latest AI news", "weather in Pune", "search kotlin coroutines", "who is the CEO of OpenAI")
        for (prompt in live) {
            val action = SmartRouter.route(prompt, userWebToggle = false)
            assertTrue("Expected RunLlm for '$prompt'", action is RouteAction.RunLlm)
            assertTrue("Expected auto web search for '$prompt'", (action as RouteAction.RunLlm).autoWebSearch)
        }
    }

    @Test
    fun smartRouter_mathRequiresOperator() {
        val yearAction = SmartRouter.route("what is 2026?", userWebToggle = false)
        assertTrue(yearAction is RouteAction.RunLlm)

        val mathAction = SmartRouter.route("calculate 438 * 29", userWebToggle = false)
        assertEquals(RouteAction.InstantReply("Exact answer: 12702"), mathAction)
    }

    @Test
    fun businessKnowledge_strictChatAvoidsFalsePositives() {
        assertEquals("", BusinessKnowledge.retrieveContext("what is the capital of India?", strictForGeneralChat = true))
        assertEquals("", BusinessKnowledge.retrieveContext("explain Python framework", strictForGeneralChat = true))
        assertTrue(BusinessKnowledge.retrieveContext("how does web4cause build NGO websites?", strictForGeneralChat = true).contains("web4cause.com"))
    }

    @Test
    fun businessKnowledge_customFaqOverridesFallback() {
        val faqs = listOf(CustomFaqItem(listOf("coupon", "promo"), "Use code NGO50 at checkout!"))
        val reply = BusinessKnowledge.quickFallbackReply("Do you have a coupon?", "Jarvis", includeIntro = false, customFaqs = faqs)
        assertEquals("Use code NGO50 at checkout!", reply)
    }

    @Test
    fun businessKnowledge_pricingCheckedBeforeRegistration() {
        val reply = BusinessKnowledge.quickFallbackReply("how much to post a job?", "Jarvis", includeIntro = false)
        assertTrue(reply.contains("pricing", ignoreCase = true))
        assertTrue(reply.contains("FREE till 31st March 2027"))
    }

    @Test
    fun jarvisSchedule_handlesDaytimeAndOvernight() {
        assertTrue(JarvisStore.isWithinSchedule(enabled = false, startHour = 21, endHour = 9, currentHour = 14))
        // Overnight 21 -> 9
        assertTrue(JarvisStore.isWithinSchedule(enabled = true, startHour = 21, endHour = 9, currentHour = 22))
        assertTrue(JarvisStore.isWithinSchedule(enabled = true, startHour = 21, endHour = 9, currentHour = 3))
        assertFalse(JarvisStore.isWithinSchedule(enabled = true, startHour = 21, endHour = 9, currentHour = 12))
        // Daytime 9 -> 18
        assertTrue(JarvisStore.isWithinSchedule(enabled = true, startHour = 9, endHour = 18, currentHour = 10))
        assertFalse(JarvisStore.isWithinSchedule(enabled = true, startHour = 9, endHour = 18, currentHour = 19))
    }

    @Test
    fun markdownHelper_splitsThinkingClosedOpenAndLegacy() {
        val closed = MarkdownHelper.splitThinking("<think>\nStep 1\n</think>\nHello there!")
        assertTrue(closed.hasThinking)
        assertFalse(closed.isStillThinking)
        assertEquals("Step 1", closed.thinking)
        assertEquals("Hello there!", closed.answer)

        val open = MarkdownHelper.splitThinking("<think>\nStill thinking...")
        assertTrue(open.hasThinking)
        assertTrue(open.isStillThinking)
        assertEquals("Still thinking...", open.thinking)

        val legacy = MarkdownHelper.splitThinking("💭 Thinking:\nCheck facts\n\nAnswer:\nDone!\n\nSources:\n• Example")
        assertTrue(legacy.hasThinking)
        assertEquals("Check facts", legacy.thinking)
        assertEquals("Done!", MarkdownHelper.toPlainAnswer("💭 Thinking:\nCheck facts\n\nAnswer:\nDone!\n\nSources:\n• Example"))
    }

    @Test
    fun localRag_extractsFlateDecodePdfText() {
        val streamContent = "BT (Hello Compressed PDF World) Tj [(Offline) -10 ( AI)] TJ ET".toByteArray(Charsets.ISO_8859_1)
        val deflater = Deflater()
        deflater.setInput(streamContent)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()

        val pdfHeader = "%PDF-1.4\n1 0 obj\n<< /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1)
        val pdfFooter = "\nendstream\nendobj\n%%EOF".toByteArray(Charsets.ISO_8859_1)
        val pdfBytes = pdfHeader + out.toByteArray() + pdfFooter

        val extracted = LocalRagEngine.extractBasicPdfText(pdfBytes)
        assertTrue("Expected extracted PDF text, got: $extracted", extracted.contains("Hello Compressed PDF World"))
        assertTrue("Expected TJ array text, got: $extracted", extracted.contains("Offline AI"))
    }

    @Test
    fun officeFileUtils_roundTripsDocxAndXlsx() {
        val tmpDir: File = Files.createTempDirectory("offlineai_test").toFile()
        try {
            val docx = File(tmpDir, "sample.docx")
            OfficeFileUtils.writeDocx("Report Title", "# Heading\n- First bullet\nBody paragraph.", docx)
            val text = OfficeFileUtils.readDocxText(docx.readBytes())
            assertTrue(text.contains("Report Title"))
            assertTrue(text.contains("First bullet"))
            assertTrue(text.contains("Body paragraph."))

            val xlsx = File(tmpDir, "sample.xlsx")
            val rows = OfficeFileUtils.parseTableRows("| Name | Score |\n|---|---|\n| Asha | 95 |")
            OfficeFileUtils.writeXlsx("Scores", rows, xlsx)
            val csv = OfficeFileUtils.readXlsxAsCsv(xlsx.readBytes())
            assertTrue(csv.contains("Name | Score"))
            assertTrue(csv.contains("Asha | 95"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun modelCatalog_recommendsAppropriateTierForRam() {
        assertEquals("smollm2-135m", ModelCatalog.recommendedModelIdForRamGb(2.0))
        assertEquals("gemma-3-1b", ModelCatalog.recommendedModelIdForRamGb(3.0))
        assertEquals("qwen2.5-1.5b", ModelCatalog.recommendedModelIdForRamGb(4.0))
        assertEquals("qwen2.5-3b", ModelCatalog.recommendedModelIdForRamGb(6.0))
        assertEquals("gemma-3-4b", ModelCatalog.recommendedModelIdForRamGb(8.0))
    }

    @Test
    fun mindMapAndPptParsers_parseStructuredOutput() {
        val root = MindMapParser.parseFromAiOutput("- AI\n  - Models\n    - Gemma\n  - Apps", "AI")
        assertEquals("AI", root.label)
        assertTrue(root.countNodes() >= 4)

        val slides = PptParser.parseFromAiOutput("Slide 1: Intro\n- Point A\n- Point B\nSlide 2: Summary\n- Point C", "Deck")
        assertEquals(2, slides.size)
        assertEquals("Intro", slides[0].title)
        assertEquals(2, slides[0].bullets.size)
    }

    @Test
    fun updateChecker_comparesSemanticVersions() {
        assertTrue(UpdateChecker.compareVersions("v2.8.0", "2.7.0") > 0)
        assertTrue(UpdateChecker.compareVersions("v2.10.0", "2.9.5") > 0)
        assertEquals(0, UpdateChecker.compareVersions("v2.8.0", "2.8.0"))
        assertTrue(UpdateChecker.compareVersions("v2.6.9", "2.8.0") < 0)
    }

    @Test
    fun markdownHelper_detectsTablesAndExtractsCodeBlocks() {
        assertTrue(MarkdownHelper.isTableSeparatorLine("|---|---|"))
        assertTrue(MarkdownHelper.isTableSeparatorLine("| :---: | ---: |"))
        assertFalse(MarkdownHelper.isTableSeparatorLine("| Name | Age |"))

        val blocks = MarkdownHelper.extractCodeBlocks("Here:\n```kotlin\nval x = 1\n```\nDone.")
        assertEquals(1, blocks.size)
        assertEquals("val x = 1", blocks[0])
    }

    @Test
    fun jarvisStore_buildsLeadsSummaryAndExcelRows() {
        val leads = listOf(
            JarvisLead("2026-12-29 10:00", "Asha", "web4cause", "Need NGO site", "Visit web4cause.com"),
            JarvisLead("2026-12-29 10:05", "Asha", "pricing", "Cost?", "Free till 2027")
        )
        val summary = JarvisStore.buildLeadsSummary(leads)
        assertTrue(summary.contains("1 unique contact(s)"))
        assertTrue(summary.contains("2 message(s)"))
        val rows = JarvisStore.leadsToExcelRows(leads)
        assertEquals(3, rows.size) // header + 2 leads
        assertEquals("Contact", rows[0][1])
    }

    @Test
    fun promptTemplates_keepsDefaultBlankAndIncludesPersonas() {
        assertEquals("", PromptTemplates.all.first().systemPrompt)
        assertTrue(PromptTemplates.all.size >= 5)
    }

    @Test
    fun localRag_stemmingNormalizesCommonSuffixes() {
        assertEquals("donat", LocalRagEngine.stem("donations").removeSuffix("ion"))
        assertEquals("website", LocalRagEngine.stem("websites"))
        assertEquals("runn", LocalRagEngine.stem("running"))
        assertEquals("applicat", LocalRagEngine.stem("applications").removeSuffix("ion"))
        assertEquals("city", LocalRagEngine.stem("cities"))
    }

    @Test
    fun ggufMetadataReader_parsesSyntheticGgufV3Header() {
        val out = ByteArrayOutputStream()
        fun writeU32(v: Int) {
            val bb = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(v)
            out.write(bb.array())
        }
        fun writeU64(v: Long) {
            val bb = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(v)
            out.write(bb.array())
        }
        fun writeStr(s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            writeU64(b.size.toLong())
            out.write(b)
        }

        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeU32(3) // version
        writeU64(0L) // tensor count
        writeU64(4L) // kv count

        writeStr("general.architecture"); writeU32(8); writeStr("qwen3")
        writeStr("general.name"); writeU32(8); writeStr("Qwen3-1.7B-Test")
        writeStr("qwen3.context_length"); writeU32(4); writeU32(32768)
        writeStr("tokenizer.chat_template"); writeU32(8); writeStr("<think>{% if tools %}{{ tool_call }}{% endif %}")

        val meta = GgufMetadataReader.read(java.io.ByteArrayInputStream(out.toByteArray()))!!
        assertEquals("qwen3", meta.architecture)
        assertEquals("Qwen3-1.7B-Test", meta.modelName)
        assertEquals(32768, meta.contextLength)
        assertTrue(meta.supportsThinkTag)
        assertTrue(meta.supportsToolsTemplate)
        assertTrue(meta.formatSummary().contains("32K ctx"))
    }

    @Test
    fun modelCapabilities_detectsThinkingCodingVisionAndFast() {
        val r1 = ModelCapabilitiesDetector.detect("DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf", 1_117_000_000L)
        assertTrue(r1.hasNativeThinking)
        assertEquals("", ModelCapabilitiesDetector.thinkingInstructionFor(r1, userWantsThinking = true))
        assertEquals(512, ModelCapabilitiesDetector.recommendedMaxTokens(256, r1, userWantsThinking = true))

        val coder = ModelCapabilitiesDetector.detect("qwen2.5-coder-1.5b-instruct-q4_k_m.gguf", 1_117_000_000L)
        assertTrue(coder.isCodingSpecialist)
        assertTrue(coder.supportsTools)

        val gemmaVision = ModelCapabilitiesDetector.detect("google_gemma-3-4b-it-Q4_K_M.gguf", 2_489_000_000L)
        assertTrue(gemmaVision.isVisionCapable)
        assertTrue(gemmaVision.isRagStrong)

        val hfFutureVision = ModelCapabilitiesDetector.detect("SomeFutureModel-2B.gguf", 1_200_000_000L, repoHasMmproj = true)
        assertTrue(hfFutureVision.isVisionCapable)

        val tiny = ModelCapabilitiesDetector.detect("SmolLM2-135M-Instruct-Q4_K_M.gguf", 105_000_000L)
        assertTrue(tiny.isFastTier)
        assertFalse(tiny.hasNativeThinking)
        assertTrue(ModelCapabilitiesDetector.thinkingInstructionFor(tiny, userWantsThinking = true).contains("<think>"))
    }

    @Test
    fun agentToolExecutor_parsesAllowedToolsAndRejectsUnknown() {
        val call = AgentToolExecutor.parseToolCall("""<tool>{"name":"web_search","arg":"Pune weather"}</tool>""")
        assertEquals(AgentToolCall("web_search", "Pune weather"), call)

        val unknown = AgentToolExecutor.parseToolCall("""<tool>{"name":"delete_everything","arg":"*"}</tool>""")
        assertEquals(null, unknown)

        val cleaned = AgentToolExecutor.stripToolTags("""Sure! <tool>{"name":"calc","arg":"2+2"}</tool> Done.""")
        assertEquals("Sure!  Done.", cleaned)
    }

    @Test
    fun codeFileHelper_detectsExtensionsAndHtmlPreview() {
        assertEquals("py", CodeFileHelper.extensionForLanguage("python"))
        assertEquals("kt", CodeFileHelper.extensionForLanguage("kotlin"))
        assertEquals("sql", CodeFileHelper.extensionForLanguage("sql"))
        assertEquals("html", CodeFileHelper.extensionForLanguage("", "<div><h1>Hi</h1></div>"))
        assertEquals("py", CodeFileHelper.extensionForLanguage("", "def greet(name):\n    print(name)"))

        val htmlBlock = CodeBlock("html", "<div>Hello</div>")
        assertTrue(CodeFileHelper.isHtmlPreviewable(htmlBlock))
        assertTrue(CodeFileHelper.wrapHtmlIfNeeded(htmlBlock.code).contains("<!DOCTYPE html>"))
        assertFalse(CodeFileHelper.isHtmlPreviewable(CodeBlock("python", "print(1)")))

        val typed = MarkdownHelper.extractTypedCodeBlocks("Demo:\n```js\nconsole.log(42)\n```")
        assertEquals(1, typed.size)
        assertEquals("js", typed[0].language)
        assertEquals("console.log(42)", typed[0].code)
    }

    @Test
    fun tokenStatsHelper_formatsOfflineStats() {
        assertEquals(0, TokenStatsHelper.estimateTokens("   "))
        assertTrue(TokenStatsHelper.estimateTokens("Hello world, this is a test!") >= 6)
        val line = TokenStatsHelper.formatOfflineStats(promptTokens = 40, outputTokens = 60, elapsedSeconds = 2.0, chunksCount = 60)
        assertTrue(line.contains("100 tok (40 in / 60 out)"))
        assertTrue(line.contains("30.0 tok/s"))
        assertTrue(line.contains("\$0.00 offline"))
    }
}
