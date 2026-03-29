package com.zarf.mail.ui.util

enum class MailRenderStrategy {
    GMAIL_STYLE,
    THUNDERBIRD_STYLE,
    OUTLOOK_STYLE
}

object MailRenderEngine {
    private const val ROOT_CLASS_NAME = "zarf-message-root"
    private const val MAIN_CONTENT_CLASS_NAME = "zarf-message-main-content"

    @Suppress("UNUSED_PARAMETER")
    fun render(
        rawHtml: String,
        isDark: Boolean,
        strategy: MailRenderStrategy,
        backgroundColorHex: String? = null,
        preserveOriginalColors: Boolean = false,
        forceDesktopViewport: Boolean = false
    ): String {
        if (rawHtml.isBlank()) return ""

        val viewportMeta = when (strategy) {
            MailRenderStrategy.GMAIL_STYLE,
            MailRenderStrategy.THUNDERBIRD_STYLE,
            MailRenderStrategy.OUTLOOK_STYLE -> {
                // Thunderbird behavior: always layout against device width.
                """<meta name="viewport" content="width=device-width"/>"""
            }
        }

        val headHtml = buildThunderbirdHeadHtml(viewportMeta = viewportMeta)

        val htmlProcessor = ThunderbirdHtmlProcessor(
            customClasses = setOf(ROOT_CLASS_NAME, MAIN_CONTENT_CLASS_NAME),
            headHtmlProvider = { headHtml }
        )

        return htmlProcessor.processForDisplay(rawHtml)
    }

    private fun buildThunderbirdHeadHtml(viewportMeta: String): String {
        return """
            $viewportMeta
            <style>
              body { font-size: 0.9rem; }
              .clear:after {
                content: "";
                clear: both;
                display: block;
              }
              .$ROOT_CLASS_NAME {
                display: block;
                user-select: auto;
                -webkit-user-select: auto;
              }
              .$ROOT_CLASS_NAME.$MAIN_CONTENT_CLASS_NAME {
                width: 100%;
                overflow-wrap: break-word;
                padding: 0 8px;
              }
              .$ROOT_CLASS_NAME.$MAIN_CONTENT_CLASS_NAME pre {
                white-space: pre-wrap;
              }
              .$ROOT_CLASS_NAME.$MAIN_CONTENT_CLASS_NAME blockquote {
                margin: auto 0 auto 0.8ex !important;
                padding-left: 1ex !important;
                border-left-width: 1px !important;
                border-left-style: solid !important;
                border-left-color: #cccccc;
              }
            </style>
        """.trimIndent()
    }
}
