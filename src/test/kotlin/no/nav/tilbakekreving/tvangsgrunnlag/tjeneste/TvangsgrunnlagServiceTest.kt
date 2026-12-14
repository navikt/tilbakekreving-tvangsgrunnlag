package no.nav.tilbakekreving.tvangsgrunnlag.tjeneste

import kotlinx.coroutines.runBlocking
import no.nav.tilbakekreving.tvangsgrunnlag.klient.MidlertidigSafClient
import no.nav.tilbakekreving.tvangsgrunnlag.klient.MidlertidigSkeKravClient
import no.nav.tilbakekreving.tvangsgrunnlag.klient.SafClient
import no.nav.tilbakekreving.tvangsgrunnlag.klient.TilbakekrevingBackendClient
import no.nav.tilbakekreving.tvangsgrunnlag.modell.VedtaksdokumentReferanse
import no.nav.tilbakekreving.tvangsgrunnlag.tvangsgrunnlagRequest
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TvangsgrunnlagServiceTest {
    private fun service(
        backend: TilbakekrevingBackendClient,
        saf: SafClient = MidlertidigSafClient(),
    ) = TvangsgrunnlagServiceImpl(
        backend,
        MidlertidigSkeKravClient(),
        saf,
    )

    @Test
    fun `vedtakId utledes uten prefiks og ledende nuller`() =
        runBlocking<Unit> {
            var mottattVedtakId: String? = null
            val backend =
                object : TilbakekrevingBackendClient {
                    override suspend fun hentVedtaksdokumenter(vedtakId: String): List<VedtaksdokumentReferanse> {
                        mottattVedtakId = vedtakId
                        return listOf(VedtaksdokumentReferanse("111", "1"))
                    }
                }

            service(backend).hentTvangsgrunnlag(tvangsgrunnlagRequest())
            assertEquals("123456", mottattVedtakId)
        }

    @Test
    fun `tom liste fra tilbakekreving-backend`() =
        runBlocking<Unit> {
            val backend =
                object : TilbakekrevingBackendClient {
                    override suspend fun hentVedtaksdokumenter(vedtakId: String) = emptyList<VedtaksdokumentReferanse>()
                }

            assertNull(service(backend).hentTvangsgrunnlag(tvangsgrunnlagRequest()))
        }

    @Test
    fun `feil fra tilbakekreving-backend`() =
        runBlocking<Unit> {
            val backend =
                object : TilbakekrevingBackendClient {
                    override suspend fun hentVedtaksdokumenter(vedtakId: String): List<VedtaksdokumentReferanse> = error("nede")
                }

            assertFailsWith<TilbakekrevingBackendException> { service(backend).hentTvangsgrunnlag(tvangsgrunnlagRequest()) }
        }

    @Test
    fun `flere vedtaksdokumenter fra tilbakekreving-backend`() =
        runBlocking<Unit> {
            val dokumenter = listOf(VedtaksdokumentReferanse("111", "1"), VedtaksdokumentReferanse("222", "2"))
            val backend =
                object : TilbakekrevingBackendClient {
                    override suspend fun hentVedtaksdokumenter(vedtakId: String) = dokumenter
                }
            val hentetFraSaf = mutableListOf<VedtaksdokumentReferanse>()
            val saf =
                object : SafClient {
                    override suspend fun hentPdf(dokument: VedtaksdokumentReferanse): ByteArray {
                        hentetFraSaf += dokument
                        return "pdf-${dokument.journalpostId}".toByteArray()
                    }

                    override fun hentBrukerFnr(journalpostId: String): String? = null
                }

            val zip = service(backend, saf).hentTvangsgrunnlag(tvangsgrunnlagRequest())!!

            val innhold =
                ZipInputStream(zip.inputStream()).use { zipInput ->
                    generateSequence { zipInput.nextEntry }.associate { it.name to zipInput.readBytes().decodeToString() }
                }
            assertEquals(dokumenter, hentetFraSaf)
            assertEquals(mapOf("111-1.pdf" to "pdf-111", "222-2.pdf" to "pdf-222"), innhold)
        }

    @Test
    fun `feil fra SAF`() =
        runBlocking<Unit> {
            val backend =
                object : TilbakekrevingBackendClient {
                    override suspend fun hentVedtaksdokumenter(vedtakId: String) = listOf(VedtaksdokumentReferanse("111", "1"))
                }
            val saf =
                object : SafClient {
                    override suspend fun hentPdf(dokument: VedtaksdokumentReferanse): ByteArray = error("nede")

                    override fun hentBrukerFnr(journalpostId: String): String? = null
                }

            assertFailsWith<SafException> { service(backend, saf).hentTvangsgrunnlag(tvangsgrunnlagRequest()) }
        }
}
