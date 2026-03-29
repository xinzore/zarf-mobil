package com.zarf.mail.ui.util

import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Tag
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

internal class ThunderbirdHtmlProcessor(
    private val customClasses: Set<String>,
    private val headHtmlProvider: () -> String
) {
    private val htmlSanitizer = HtmlSanitizer()

    fun processForDisplay(html: String): String {
        return htmlSanitizer.sanitize(html)
            .addCustomHeadContents()
            .addCustomClasses()
            .toCompactString()
    }

    private fun Document.addCustomHeadContents() = apply {
        head().append(headHtmlProvider())
    }

    private fun Document.toCompactString(): String {
        outputSettings()
            .prettyPrint(false)
            .indentAmount(0)
        return html()
    }

    private fun Document.addCustomClasses() = apply {
        if (customClasses.isNotEmpty()) {
            body().apply {
                customClasses.forEach(::addClass)
            }
        }
    }
}

private class HtmlSanitizer {
    private val headCleaner = HeadCleaner()
    private val bodyCleaner = BodyCleaner()

    fun sanitize(html: String): Document {
        val dirtyDocument = Jsoup.parse(html)
        val cleanedDocument = bodyCleaner.clean(dirtyDocument)
        headCleaner.clean(dirtyDocument, cleanedDocument)
        return cleanedDocument
    }
}

private class HeadCleaner {
    fun clean(dirtyDocument: Document, cleanedDocument: Document) {
        copySafeNodes(dirtyDocument.head(), cleanedDocument.head())
    }

    private fun copySafeNodes(source: Element, destination: Element) {
        val cleaningVisitor = CleaningVisitor(source, destination)
        NodeTraversor.traverse(cleaningVisitor, source)
    }
}

private class CleaningVisitor(
    private val root: Element,
    private var destination: Element
) : NodeVisitor {
    private var elementToSkip: Element? = null

    override fun head(source: Node, depth: Int) {
        if (elementToSkip != null) return

        if (source is Element) {
            if (isSafeTag(source)) {
                val sourceTag = source.tagName()
                val destinationAttributes = source.attributes().clone()
                val destinationChild = Element(Tag.valueOf(sourceTag), source.baseUri(), destinationAttributes)
                destination.appendChild(destinationChild)
                destination = destinationChild
            } else if (source !== root) {
                elementToSkip = source
            }
        } else if (source is TextNode) {
            val destinationText = TextNode(source.wholeText)
            destination.appendChild(destinationText)
        } else if (source is DataNode && isSafeTag(source.parent())) {
            val destinationData = DataNode(source.wholeData)
            destination.appendChild(destinationData)
        }
    }

    override fun tail(source: Node, depth: Int) {
        if (source === elementToSkip) {
            elementToSkip = null
        } else if (source is Element && isSafeTag(source)) {
            destination = destination.parent() ?: error("Missing parent")
        }
    }

    private fun isSafeTag(node: Node?): Boolean {
        if (node == null || isMetaRefresh(node)) return false
        val tag = node.nodeName().lowercase()
        return tag in ALLOWED_HEAD_TAGS
    }

    private fun isMetaRefresh(node: Node): Boolean {
        val tag = node.nodeName().lowercase()
        if (tag != "meta") return false
        val attributeValue = node.attributes().getIgnoreCase("http-equiv").trim().lowercase()
        return attributeValue == "refresh"
    }
}

private class BodyCleaner {
    private val cleaner: Cleaner
    private val allowedBodyAttributes = setOf(
        "id", "class", "dir", "lang", "style",
        "alink", "background", "bgcolor", "link", "text", "vlink"
    )

    init {
        val allowList = Safelist.relaxed()
            .addTags(
                "font", "hr", "ins", "del", "center", "map", "area", "title", "tt", "kbd", "samp", "var", "style", "s"
            )
            .addAttributes("font", "color", "face", "size")
            .addAttributes("a", "name")
            .addAttributes("div", "align")
            .addAttributes("table", "align", "background", "bgcolor", "border", "cellpadding", "cellspacing", "width")
            .addAttributes("tr", "align", "background", "bgcolor", "valign")
            .addAttributes(
                "th",
                "align", "background", "bgcolor", "colspan", "headers", "height", "nowrap", "rowspan", "scope",
                "sorted", "valign", "width"
            )
            .addAttributes(
                "td",
                "align", "background", "bgcolor", "colspan", "headers", "height", "nowrap", "rowspan", "scope",
                "valign", "width"
            )
            .addAttributes("map", "name")
            .addAttributes("area", "shape", "coords", "href", "alt")
            .addProtocols("area", "href", "http", "https")
            .addAttributes("img", "usemap")
            .addAttributes(":all", "class", "style", "id", "dir")
            .addProtocols("img", "src", "http", "https", "cid", "data")
            // Thunderbird behavior: allow all URI schemes for links.
            .removeProtocols("a", "href", "ftp", "http", "https", "mailto")

        cleaner = Cleaner(allowList)
    }

    fun clean(dirtyDocument: Document): Document {
        val cleanedDocument = cleaner.clean(dirtyDocument)
        copyDocumentType(dirtyDocument, cleanedDocument)
        copyBodyAttributes(dirtyDocument, cleanedDocument)
        moveStyleTagsOutOfAnchors(cleanedDocument)
        return cleanedDocument
    }

    private fun copyDocumentType(dirtyDocument: Document, cleanedDocument: Document) {
        dirtyDocument.documentType()?.let { documentType ->
            cleanedDocument.insertChildren(0, documentType)
        }
    }

    private fun copyBodyAttributes(dirtyDocument: Document, cleanedDocument: Document) {
        val cleanedBody = cleanedDocument.body()
        for (attribute in dirtyDocument.body().attributes()) {
            if (attribute.key !in allowedBodyAttributes) continue

            if (attribute.hasDeclaredValue()) {
                cleanedBody.attr(attribute.key, attribute.value)
            } else {
                cleanedBody.attr(attribute.key, true)
            }
        }
    }

    private fun moveStyleTagsOutOfAnchors(document: Document) {
        document.select("a style").forEach { styleEl ->
            val a = styleEl.closest("a") ?: return@forEach
            val html = styleEl.outerHtml()
            styleEl.remove()
            a.before(html)
        }
    }
}

private val ALLOWED_HEAD_TAGS = listOf("style", "meta", "base")

