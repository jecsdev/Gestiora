package com.jecsdev.gestiora.presentation.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrivacyPolicyHtmlTest {
    @Test
    fun extractsOnlyTheOfficialArticleInDocumentOrder() {
        val html = """
            <header><p>Navigation</p></header>
            <article class="news"><p>Other article</p></article>
            <article class='page policy-article'>
                <section id="data">
                    <h2>Donn&#233;es &amp; confidentialit&#233;</h2>
                    <p>Texto <strong>de prueba</strong><br>en dos l&#237;neas.</p>
                    <script>const fake = "<p>script content</p>";</script>
                    <p>&lt;example&gt; &#x1F44D;</p>
                </section>
                <section id="contact">
                    <p><a href="/assets/contact.txt" data-contact-subject="Privacy &amp; data">Contact us</a></p>
                </section>
            </article>
            <footer><p>Footer</p></footer>
        """.trimIndent()

        assertEquals(
            listOf(
                PolicyBlock("Donn\u00e9es & confidentialit\u00e9", heading = true),
                PolicyBlock("Texto de prueba en dos l\u00edneas."),
                PolicyBlock("<example> \ud83d\udc4d"),
                PolicyBlock("Contact us", contactSubject = "Privacy & data"),
            ),
            parsePrivacyPolicy(html),
        )
    }

    @Test
    fun rejectsPagesWithoutPolicyContent() {
        assertTrue(parsePrivacyPolicy("<main><p>Temporary site error</p></main>").isEmpty())
        assertTrue(parsePrivacyPolicy("<article class='policy-article'><p> </p></article>").isEmpty())
    }
}
