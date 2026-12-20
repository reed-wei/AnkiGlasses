package com.example.ankiglasses

import org.jsoup.Jsoup

internal data class CardFrontDisclosure(
    val label: String,
    val collapsed: ReviewSide,
    val expanded: ReviewSide
) {
    companion object {
        private val targetId = Regex("""\bgetElementById\(\s*(['"])([\w-]+)\1\s*\)""")
        private val hidden = Regex("""(?:^|;)\s*display\s*:\s*none\s*(?:!important\s*)?(?=;|$)""",
            RegexOption.IGNORE_CASE)

        fun extract(html: String): CardFrontDisclosure? {
            val doc = Jsoup.parse(html)
            for (button in doc.select("button[onclick]")) {
                val handler = button.attr("onclick")
                if (!handler.contains(".style.display")) continue
                val target = doc.getElementById(targetId.find(handler)?.groupValues?.get(2) ?: continue) ?: continue
                val style = target.attr("style")
                if (!hidden.containsMatchIn(style) || target.parents().any { it == button } ||
                    button.parents().any { it == target }
                ) continue
                val label = button.text().ifBlank { continue }
                button.remove()
                target.attr("style", hidden.replace(style, ""))
                if (target.attr("style").trim(' ', ';').isEmpty()) target.removeAttr("style")
                val expanded = ReviewSide.parseMarkup(doc.html())
                target.remove()
                return CardFrontDisclosure(label, ReviewSide.parseMarkup(doc.html()), expanded)
            }
            return null
        }
    }
}
