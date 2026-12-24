package com.maxrave.simpmusic.ui.screen.other

// What is taken out of a log before it leaves the device. The files themselves are the app's own;
// an exported one is pasted into chats and issues.

/** A line longer than this is cut: Android's regex engine overflows its stack on a very long one. */
internal const val MAX_LOG_LINE_CHARS = 4_000

private const val GONE = "[redacted]"
internal const val LINE_LEFT_OUT = "[a line was left out: it could not be checked for private data]"

// "sig=", "&sig=", and the same inside a URL that was itself encoded or written as JSON.
private const val PARAM_START = """(?:[?&;]|%3F|%26|\\u0026)"""

/**
 * Patterns, not a parser: a log line has no grammar to parse. Each one only ever has to err towards
 * removing too much. They run in this order, so a whole header goes before its parts are looked at.
 */
private val PATTERNS =
    listOf(
        // Whole headers, as text or as a JSON field.
        Regex("""(?i)\b((?:proxy-)?authorization|(?:set-)?cookies?|x-(?:goog-)?api-key)("?\s*[:=]\s*).+""") to "$1$2$GONE",
        // User and password in front of a host.
        Regex("""(://)[^/\s@"']{1,200}@""") to "$1$GONE@",
        // googlevideo as a path (HLS and DASH): every part of it is signed or says who asked.
        Regex("""(?i)(googlevideo\.com/(?:videoplayback|api/manifest)[^/?\s]*/)[^\s"']+""") to "$1$GONE",
        // Sign-in cookies by name, wherever they appear.
        Regex(
            """\b(SAPISID|APISID|HSID|SSID|SID|SIDCC|NID|LOGIN_INFO|VISITOR_INFO1_LIVE|VISITOR_PRIVACY_METADATA|YSC|sp_dc|sp_key|sp_t|__Secure-[\w-]+)(\s*[=:]\s*)[^;,\s&"']+""",
        ) to "$1$2$GONE",
        // Netscape cookie-file rows (domain, flag, path, secure, expiry, name, value), tab separated.
        Regex("""((?:TRUE|FALSE)\t\d+\t[^\t]+\t)[^\t]+""") to "$1$GONE",
        Regex("""(?i)\b(bearer\s+|SAPISID\w*HASH\s+)[\w.~+/=-]+""") to "$1$GONE",
        Regex("""(?i)\b(basic\s+)[\w+/=-]{12,}""") to "$1$GONE",
        // Signed or identifying query parameters: googlevideo, CloudFront, Akamai, S3, Google storage, OAuth.
        Regex(
            """(?i)($PARAM_START(?:key|token|tok|code|state|auth|sig|lsig|signature|sign|sparams|lsparams|hmac|hash|hdnts|hdnea|policy|key-pair-id|ip|n|pot|ei|cpn|id|expire|session|sid|user|username|email|sk|secret|(?:x-(?:amz|goog)-[\w-]+)|[\w-]*(?:token|secret|api_?key|api_sig|password|signature))(?:=|%3D))[^&;\s"'\\]+""",
        ) to "$1$GONE",
        // The same names as fields of JSON or of a printed object.
        Regex(
            """(?i)(\b[\w-]*(?:token|secret|password|passwd|api_?key|api_sig|session_?(?:key|id)|visitor_?data|data_?sync_?id)["']?\s*[:=]\s*["']?)[^\s"',;&)\}\]]+""",
        ) to "$1$GONE",
        // Keys by the prefix their maker gives them: OpenAI, OpenRouter, Anthropic and DeepSeek (sk-),
        // Groq, xAI, Cerebras, Fireworks, Hugging Face, Replicate, Perplexity, NVIDIA, Together, Google, GitHub.
        Regex("""\b(sk[-_]|gsk_|xai-|csk-|fw_|hf_|r8_|pplx-|nvapi-|tgp_|AIza|AQ\.|ya29\.|1//0|gh[pousr]_|github_pat_)[\w.-]{12,}""") to "$1$GONE",
        // JSON web tokens.
        Regex("""\beyJ[\w-]{8,}(?:\.[\w-]*)*""") to GONE,
        // Keys with no prefix (Mistral, Cohere, Cloudflare): long, with a capital, a digit and a letter
        // past f, which leaves commit ids and checksums readable. YouTube's list ids are let through.
        Regex("""\b(?!PL|VL|RD|OLAK5uy)(?=[A-Za-z]*\d)(?=[a-z0-9]*[A-Z])(?=[A-Za-z0-9]*[g-zG-Z])[A-Za-z0-9]{32,}\b""") to GONE,
        Regex("""[\w.+-]{1,64}(?:@|%40)[\w-]{1,63}(?:\.[\w-]{1,63})+""") to "[email]",
        // The listener's address, as an /ip/… path segment.
        Regex("""(?i)(/ip/)[0-9a-f:.]+""") to "$1$GONE",
        // The account's name on a computer.
        Regex("""(?i)([/\\](?:Users|home)[/\\]+)[^/\\\s"']+""") to "$1[user]",
    )

/** [text] without cookies, tokens, keys, signatures, addresses and emails. Line by line: see [redactLines]. */
internal fun redactLog(text: String): String = redactLines(text) { line -> PATTERNS.fold(line) { acc, (pattern, to) -> pattern.replace(acc, to) } }

/** Applies [redact] to each line. A line it fails on is left out, never passed on as it was. */
internal fun redactLines(
    text: String,
    redact: (String) -> String,
): String =
    text.lineSequence().joinToString("\n") { line ->
        try {
            redact(line.take(MAX_LOG_LINE_CHARS))
        } catch (_: Throwable) {
            // Throwable: a regex that runs out of stack is an Error.
            LINE_LEFT_OUT
        }
    }
