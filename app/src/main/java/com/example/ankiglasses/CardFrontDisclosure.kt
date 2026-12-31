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
            val (button, target) = find(doc) ?: return null
            val label = button.text()
            button.remove()
            reveal(target)
            val expanded = ReviewSide.parseMarkup(doc.html())
            target.remove()
            return CardFrontDisclosure(label, ReviewSide.parseMarkup(doc.html()), expanded)
        }

        internal fun reveal(target: org.jsoup.nodes.Element) {
            target.attr("style", hidden.replace(target.attr("style"), ""))
            if (target.attr("style").trim(' ', ';').isEmpty()) target.removeAttr("style")
        }

        internal fun find(doc: org.jsoup.nodes.Document): Pair<org.jsoup.nodes.Element, org.jsoup.nodes.Element>? {
            for (button in doc.select("button[onclick]")) {
                val handler = button.attr("onclick")
                if (!handler.contains(".style.display")) continue
                val target = doc.getElementById(targetId.find(handler)?.groupValues?.get(2) ?: continue) ?: continue
                val style = target.attr("style")
                if (!hidden.containsMatchIn(style) || target.parents().any { it == button } ||
                    button.parents().any { it == target }
                ) continue
                if (button.text().isBlank()) continue
                return button to target
            }
            return null
        }
    }
}
