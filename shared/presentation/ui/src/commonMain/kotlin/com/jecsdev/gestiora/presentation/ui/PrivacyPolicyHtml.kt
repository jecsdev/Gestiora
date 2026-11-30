package com.jecsdev.gestiora.presentation.ui

internal data class PolicyBlock(val text: String, val heading: Boolean = false, val contactSubject: String? = null)

private val articlePattern = Regex("""(?is)<article\b([^>]*)>(.*?)</article\s*>""")
private val blockPattern = Regex("""(?is)<(h[1-6]|p|li)\b[^>]*>(.*?)</\1\s*>""")
private val hiddenMarkup = Regex("""(?is)<!--.*?-->|<(script|style|template)\b[^>]*>.*?</\1\s*>""")
private val lineBreak = Regex("""(?i)<br\s*/?>""")
private val htmlTag = Regex("""<[^>]+>""")
private val whitespace = Regex("""\s+""")
private val entity = Regex("""&(#x[0-9a-f]+|#\d+|[a-z][a-z0-9]+);""", RegexOption.IGNORE_CASE)
private val link = Regex("""<a\b([^>]*)>""", RegexOption.IGNORE_CASE)

// The official page keeps the policy in article.policy-article, separate from the site header and navigation.
internal fun parsePrivacyPolicy(html: String): List<PolicyBlock> {
    val document = hiddenMarkup.replace(html, "")
    val article = articlePattern.findAll(document).firstOrNull {
        "policy-article" in whitespace.split(attribute(it.groupValues[1], "class").orEmpty())
    } ?: return emptyList()

    return blockPattern.findAll(article.groupValues[2]).mapNotNull { match ->
        val tag = match.groupValues[1].lowercase()
        val markup = match.groupValues[2]
        val text = plainText(markup)
        if (text.isBlank()) return@mapNotNull null
        val contact = link.find(markup)?.groupValues?.get(1)?.takeIf {
            attribute(it, "href") == "/assets/contact.txt"
        }?.let { attribute(it, "data-contact-subject") }?.let(::plainText)
        PolicyBlock(
            text = if (tag == "li") "\u2022 $text" else text,
            heading = tag.startsWith("h"),
            contactSubject = contact,
        )
    }.toList()
}

private fun attribute(attributes: String, name: String): String? {
    val pattern = Regex("""(?:^|\s)$name\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)
    val match = pattern.find(attributes) ?: return null
    return match.groups[1]?.value ?: match.groups[2]?.value
}

private fun plainText(markup: String): String =
    entity.replace(whitespace.replace(htmlTag.replace(lineBreak.replace(markup, " "), ""), " ")) { match ->
        val value = match.groupValues[1]
        when (value) {
            "amp" -> "&"
            "apos" -> "'"
            "quot" -> "\""
            "lt" -> "<"
            "gt" -> ">"
            "nbsp" -> "\u00a0"
            "ndash" -> "\u2013"
            "mdash" -> "\u2014"
            "lsquo" -> "\u2018"
            "rsquo" -> "\u2019"
            "ldquo" -> "\u201c"
            "rdquo" -> "\u201d"
            "hellip" -> "\u2026"
            else -> {
                val code = when {
                    value.startsWith("#x", ignoreCase = true) -> value.drop(2).toIntOrNull(16)
                    value.startsWith("#") -> value.drop(1).toIntOrNull()
                    else -> null
                }
                when (code ?: -1) {
                    in 1..0xd7ff, in 0xe000..0xffff -> checkNotNull(code).toChar().toString()
                    in 0x10000..0x10ffff -> {
                        val supplementary = checkNotNull(code) - 0x10000
                        (0xd800 + (supplementary shr 10)).toChar().toString() +
                            (0xdc00 + (supplementary and 0x3ff)).toChar()
                    }
                    else -> match.value
                }
            }
        }
    }.trim()
