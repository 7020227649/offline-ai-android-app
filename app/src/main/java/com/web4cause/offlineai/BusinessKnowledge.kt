package com.web4cause.offlineai

import java.util.Locale

/**
 * Verified offline knowledge base for both businesses founded by Sagar Deshmukh (MSW):
 * 1. https://web4cause.com/ — NGO website, SEO, and donation-tech agency
 * 2. https://globalsocialworkjobs.com/ — Social sector & NGO/CSR job portal
 *
 * Used automatically by Jarvis (WhatsApp Business auto-reply) and Offline Ai chat
 * so tiny local models give accurate, grounded business answers with zero hallucination.
 */
object BusinessKnowledge {

    private data class KnowledgeChunk(
        val strongKeywords: List<String>,
        val sectorKeywords: List<String>,
        val text: String
    ) {
        val strongRegexes: List<Regex> = strongKeywords.map { kwToRegex(it) }
        val sectorRegexes: List<Regex> = sectorKeywords.map { kwToRegex(it) }
    }

    private fun kwToRegex(keyword: String): Regex {
        val escaped = Regex.escape(keyword)
        return Regex("""\b$escaped\b""", RegexOption.IGNORE_CASE)
    }

    private val chunks = listOf(
        KnowledgeChunk(
            strongKeywords = listOf("sagar deshmukh", "sagar", "deshmukh", "web4cause", "globalsocialworkjobs", "global social work jobs"),
            sectorKeywords = listOf("founder", "owner", "who are you"),
            text = "Founder: Sagar Deshmukh (MSW — Master of Social Work). He runs two platforms dedicated to the social sector: " +
                "Web4Cause (https://web4cause.com/) for NGO websites, SEO & donation systems, and " +
                "Global Social Work Jobs (https://globalsocialworkjobs.com/) for verified NGO, CSR, MSW & BSW jobs."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("web4cause", "ngo site", "ngo website", "section 8", "12a", "80g", "darpan"),
            sectorKeywords = listOf("website", "charity", "nonprofit", "non-profit", "ngo", "trust", "foundation", "web development"),
            text = "Web4Cause (https://web4cause.com/) is a specialized digital agency exclusively for NGOs, nonprofits, charitable trusts, foundations, Section 8 companies, and CSR initiatives. " +
                "Built by a social worker (MSW), it creates fast, mobile/4G-friendly websites with statutory NGO compliance (12A/80G displays, NITI Aayog Darpan ID, transparency disclosures), donor-trust design, and impact story showcases."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("ngo seo", "web4cause seo"),
            sectorKeywords = listOf("seo", "google rank", "organic traffic", "donor visibility"),
            text = "Web4Cause NGO SEO Services: Specialized Search Engine Optimization helping trusts, charities, and social enterprises rank organically on Google for cause-related keywords and get sustainable donor/grant visibility without heavy ad spend."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("80g", "10bd", "dpdp", "ngo donation"),
            sectorKeywords = listOf("donation", "donate", "razorpay", "upi", "receipt", "volunteer", "payment gateway"),
            text = "Web4Cause Donation & Impact Tools: On-site payment gateway setup (like Razorpay UPI checkout) for local and international donations, automated instant 80G PDF tax receipts, Form 10BD data pipelines, volunteer registration systems, campaign landing pages, and DPDP Act privacy-safe beneficiary/field data handling."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("globalsocialworkjobs", "global social work", "msw", "bsw", "rsw", "mph", "ngo jobs", "csr jobs"),
            sectorKeywords = listOf("job", "jobs", "vacancy", "vacancies", "hiring", "social work", "psychology", "rural management", "public health"),
            text = "Global Social Work Jobs (https://globalsocialworkjobs.com/) is a dedicated nonprofit job portal connecting MSW, BSW, RSW, Psychology, Public Health (MPH), Rural Management, and Development Studies candidates with verified NGOs, CSR foundations, charitable hospitals, and development organizations."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("hospital social work", "clinical social work", "bsw internship", "msw internship", "fieldwork"),
            sectorKeywords = listOf("internship", "fresher", "fellowship", "wfh", "ngo internship", "ngo vacancy"),
            text = "Opportunity types on Global Social Work Jobs: Full-time salaried NGO & CSR vacancies, hospital & clinical social work, fresher entry-level jobs, BSW/MSW student fieldwork internships, fellowships, remote (WFH), and international social-sector roles across India & worldwide."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("employer signup", "ngo signup", "post a job", "post job", "ngo register"),
            sectorKeywords = listOf("how to register", "register", "signup", "sign up", "create account", "onboarding", "publish job", "employer account"),
            text = "Step-by-step: How an NGO/Employer registers to post jobs on Global Social Work Jobs:\n" +
                "1. Open https://globalsocialworkjobs.com/ and tap Sign up (email/password or 1-click Google/LinkedIn).\n" +
                "2. Select the NGO / Employer account (for NGOs, trusts, foundations, societies, Section 8 companies & CSR).\n" +
                "3. Fill in your organization profile to get verified (Verified Organization badge).\n" +
                "4. Open the built-in ATS dashboard and tap Post a Job or Internship.\n" +
                "5. Listings sync automatically to Google Search & Google Jobs and are shared on the WhatsApp/Telegram channels."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("active candidate", "1-day spotlight", "globalsocialworkjobs pricing"),
            sectorKeywords = listOf("pricing", "price", "plan", "plans", "spotlight", "overage", "razorpay", "pro plan", "super plan"),
            text = "Exact Pricing on Global Social Work Jobs (https://globalsocialworkjobs.com/pricing):\n" +
                "• For Job Seekers: Free Forever (₹0) — unlimited applications, 1 PDF resume (max 2 MB), 7-stage tracker. Optional boosts: 1-Day Spotlight (₹19/24h), Active Candidate (₹199/mo).\n" +
                "• For NGOs/Employers: Completely FREE till 31st March 2027! Standard free tier gives 5 jobs + 2 NGO internships/month (resets 1st of month). Pro (15 jobs + 10 internships/mo), Super (50 jobs + 50 internships/mo), extra jobs ₹29/₹19/₹9 via Razorpay."
        ),
        KnowledgeChunk(
            strongKeywords = listOf("ngo post", "security deposit", "placement fee", "31st march 2027"),
            sectorKeywords = listOf("free", "cost", "fee", "charge", "scam", "fake", "employer"),
            text = "Pricing & Safety on Global Social Work Jobs: 100% FREE for job seekers — browsing, applying, and resume vault cost nothing. Strict anti-scam policy: zero placement or security-deposit fees. " +
                "Special offer for NGOs & employers: Posting unlimited NGO/CSR jobs on Google Search & Google Jobs is completely FREE till 31st March 2027 (normally approved employers get up to 5 active free vacancies). Register at https://globalsocialworkjobs.com/"
        ),
        KnowledgeChunk(
            strongKeywords = listOf("sevalaya", "sneha", "child help foundation", "vipla foundation", "bright future india", "civilian welfare", "renukiran", "utkarsh global"),
            sectorKeywords = listOf("resume", "ats", "job alert", "whatsapp channel", "telegram channel", "verified organization"),
            text = "Global Social Work Jobs Tools & Alerts: Free resume compression, ATS keyword checker, and salary benchmark estimator. Instant MSW/BSW/NGO job alerts via the official WhatsApp & Telegram channels. " +
                "Verified hiring employers include Sevalaya, Child Help Foundation, Vipla Foundation, Bright Future India, Civilian Welfare Foundation (CWF), Renukiran Welfare Foundation, SNEHA, and Utkarsh Global Foundation."
        )
    )

    fun isBusinessQuery(text: String): Boolean {
        return retrieveContext(text, maxChunks = 1, strictForGeneralChat = true).isNotEmpty()
    }

    /**
     * Returns concise grounded facts matching [query] (max [maxChunks] chunks).
     * When [strictForGeneralChat] is true (normal Offline Ai chat), requires either a
     * brand/domain-specific keyword OR at least 2 distinct sector keyword hits so
     * unrelated prompts ("capital of India", "Python framework") never get polluted.
     */
    fun retrieveContext(
        query: String,
        maxChunks: Int = 3,
        strictForGeneralChat: Boolean = true,
        customFaqs: List<CustomFaqItem> = emptyList()
    ): String {
        val text = query.trim()
        if (text.isEmpty()) return ""

        // Match user-editable custom FAQs first (highest priority, no rebuild required)
        val matchedCustom = customFaqs.filter { faq ->
            faq.keywords.any { kw -> kwToRegex(kw).containsMatchIn(text) }
        }.map { it.answer }

        val scored = chunks.mapNotNull { chunk ->
            val strongHits = chunk.strongRegexes.count { it.containsMatchIn(text) }
            val sectorHits = chunk.sectorRegexes.count { it.containsMatchIn(text) }
            val totalScore = strongHits * 3 + sectorHits
            val passes = if (strictForGeneralChat) {
                strongHits >= 1 || sectorHits >= 2
            } else {
                totalScore >= 1
            }
            if (passes) chunk to totalScore else null
        }.sortedByDescending { it.second }.take(maxChunks).map { it.first.text }

        val combined = (matchedCustom + scored).distinct().take(maxChunks)
        if (combined.isEmpty()) return ""
        return buildString {
            append("Verified business facts (use these accurately):\n")
            for (fact in combined) {
                append("- $fact\n")
            }
        }.trim()
    }

    /** Infers the active topic slug for lightweight multi-turn fallback continuity. */
    fun detectTopic(query: String): String? {
        val lower = query.lowercase(Locale.US)
        return when {
            lower.contains("pricing") || lower.contains("price") || lower.contains("cost") ||
                lower.contains("how much") || lower.contains("plan") || lower.contains("boost") ||
                lower.contains("spotlight") || lower.contains("active candidate") -> "pricing"

            lower.contains("register") || lower.contains("sign up") || lower.contains("signup") ||
                lower.contains("create account") || lower.contains("how to post") ||
                (lower.contains("post") && lower.contains("job")) || lower.contains("employer") ||
                lower.contains("hiring") -> "registration"

            lower.contains("web4cause") || lower.contains("website") || lower.contains("seo") ||
                lower.contains("80g") || lower.contains("12a") || lower.contains("darpan") ||
                lower.contains("razorpay") || lower.contains("donation") -> "web4cause"

            lower.contains("job") || lower.contains("vacancy") || lower.contains("internship") ||
                lower.contains("msw") || lower.contains("bsw") || lower.contains("fresher") ||
                lower.contains("globalsocialworkjobs") -> "jobs"

            else -> null
        }
    }

    /** Smart offline fallback reply when no local LLM is loaded yet (supports topic follow-ups). */
    fun quickFallbackReply(
        query: String,
        assistantName: String,
        includeIntro: Boolean,
        previousTopic: String? = null,
        isDelayedTakeover: Boolean = false,
        customFaqs: List<CustomFaqItem> = emptyList()
    ): String {
        val lower = query.lowercase(Locale.US)
        val intro = if (includeIntro) {
            if (isDelayedTakeover) {
                "Hi! I'm $assistantName, Sagar Deshmukh's assistant — Sagar is away right now, so I'm helping in the meantime. "
            } else {
                "Hi! I'm $assistantName, Sagar Deshmukh's assistant. "
            }
        } else {
            ""
        }

        // Check user-editable custom FAQs first!
        val customMatch = customFaqs.firstOrNull { faq ->
            faq.keywords.any { kw -> kwToRegex(kw).containsMatchIn(query) }
        }
        if (customMatch != null) {
            return "$intro${customMatch.answer}"
        }

        val isFollowUp = lower.contains("how much") || lower.contains("cost") || lower.contains("price") ||
            lower.contains("link") || lower.contains("share") || lower.contains("yes") ||
            lower.contains("details") || lower.contains("more info") || lower.contains("how do i") ||
            lower.contains("steps")

        val topic = detectTopic(query) ?: if (isFollowUp) previousTopic else null

        return when {
            topic == "pricing" ->
                "${intro}Pricing at https://globalsocialworkjobs.com/pricing:\n" +
                    "• Job seekers: ₹0 Free Forever (optional ₹19 1-Day Spotlight or ₹199/mo Active Candidate)\n" +
                    "• NGOs/Employers: FREE till 31st March 2027 (standard free plan: 5 jobs + 2 internships/mo)."

            topic == "registration" ->
                "${intro}Here's how an NGO can register & post jobs FREE at https://globalsocialworkjobs.com/:\n" +
                    "1) Tap Sign up (email or Google/LinkedIn)\n" +
                    "2) Choose NGO / Employer & complete org profile for verification\n" +
                    "3) Open your ATS Dashboard → Post a Job / Internship\n" +
                    "It syncs to Google Jobs & our WhatsApp/Telegram channels! (Completely FREE till 31st March 2027.)"

            topic == "web4cause" ->
                "${intro}Web4Cause (https://web4cause.com/) builds fast NGO/nonprofit websites with 12A/80G compliance, Darpan ID displays, NGO SEO, Razorpay UPI donations, and instant 80G receipts. Share your NGO details and Sagar will reply shortly!"

            topic == "jobs" ->
                "${intro}Browse verified NGO, CSR, MSW, BSW & internship openings 100% FREE (no placement fees) at https://globalsocialworkjobs.com/ — you can also join the free WhatsApp channel for instant alerts!"

            lower.contains("fee") || lower.contains("charge") || lower.contains("scam") || lower.contains("free") ->
                "${intro}Global Social Work Jobs (https://globalsocialworkjobs.com/) is 100% FREE for job seekers with a strict zero-fee anti-scam policy. For NGO websites/SEO, visit https://web4cause.com/."

            lower.contains("thank") || lower.contains("thanks") ->
                "You're welcome! Let me know if you need anything else—Sagar will also follow up as soon as he's free."

            else ->
                "${intro}I received your message! Could you tell me if this is about an NGO website/SEO (https://web4cause.com/) or NGO/MSW/BSW jobs (https://globalsocialworkjobs.com/)? Sagar will follow up soon."
        }
    }

    fun fullSummary(): String = chunks.joinToString("\n\n") { it.text }
}
