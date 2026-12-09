package no.nav.tilbakekreving.tvangsgrunnlag.klient

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import no.nav.tilbakekreving.tvangsgrunnlag.modell.VedtaksdokumentReferanse
import java.io.ByteArrayOutputStream

// Klient mot SAF (Sak og Arkiv Fasade), brukt til å hente selve PDF-innholdet for
// vedtaksdokumentene tilbakekreving-backend har pekt ut.
interface SafClient {
    suspend fun hentPdf(dokument: VedtaksdokumentReferanse): ByteArray

    fun hentBrukerFnr(journalpostId: String): String?
}

/**
 * Henter dokumenter via SAFs `henttvangsgrunnlag`-endepunkt. SAF utleverer bare dokumenter fra
 * journalposter som har tilleggsopplysningen `tvangsgrunnlag_kravid`, så vi sender ingen
 * kravid selv.
 */
class HttpSafClient(
    private val httpClient: HttpClient,
    private val baseUrl: String,
    private val hentAccessToken: suspend () -> String,
) : SafClient {
    override suspend fun hentPdf(dokument: VedtaksdokumentReferanse): ByteArray {
        // ID-ene havner i URL-stien, så vi godtar bare sifre for å hindre at de endrer stien (f.eks. "..").
        require(NUMERISK_ID.matches(dokument.journalpostId)) { "Ugyldig journalpostId" }
        require(NUMERISK_ID.matches(dokument.dokumentInfoId)) { "Ugyldig dokumentInfoId" }
        val url =
            URLBuilder(baseUrl)
                .appendPathSegments("rest", "henttvangsgrunnlag", dokument.journalpostId, dokument.dokumentInfoId)
                .build()
        return httpClient
            .get(url) {
                expectSuccess = true
                bearerAuth(hentAccessToken())
                accept(ContentType.Application.Pdf)
            }.body()
    }

    override fun hentBrukerFnr(journalpostId: String): String? =
        throw UnsupportedOperationException("Oppslag av journalpostens bruker støttes ikke av henttvangsgrunnlag-endepunktet")

    private companion object {
        val NUMERISK_ID = "\\d{1,20}".toRegex()
    }
}

class MidlertidigSafClient : SafClient {
    override fun hentBrukerFnr(journalpostId: String): String? =
        throw UnsupportedOperationException("Oppslag av journalpostens bruker krever ekte SAF-integrasjon")

    override suspend fun hentPdf(dokument: VedtaksdokumentReferanse): ByteArray =
        byggEksempelPdf(
            tittel = "Tilbakekrevingsdokument",
            linjer =
                listOf(
                    "JournalpostId: ${dokument.journalpostId}",
                    "DokumentInfoId: ${dokument.dokumentInfoId}",
                    "Dette er et eksempeldokument brukt til å kontrollere at zip-utpakking og PDF-visning fungerer.",
                    "Testinnhold brukt i tester og lokal kjøring uten SAF.",
                ),
        )

    /**
     * Bygger en minimal, men gyldig, éns-siders PDF med ren tekst.
     * Ikke bruk denne funksjonen til å generere ekte tilbakekrevingsvedtak.
     */
    private fun byggEksempelPdf(
        tittel: String,
        linjer: List<String>,
    ): ByteArray {
        fun escape(tekst: String) = tekst.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")

        val innhold =
            buildString {
                append("BT\n/F1 16 Tf\n72 720 Td\n18 TL\n")
                append("(${escape(tittel)}) Tj\n")
                append("/F1 12 Tf\n")
                linjer.forEach { linje -> append("T*\n(${escape(linje)}) Tj\n") }
                append("ET")
            }
        val innholdBytes = innhold.toByteArray(Charsets.ISO_8859_1)

        val objekter =
            listOf(
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 4 0 R >> >> " +
                    "/MediaBox [0 0 612 792] /Contents 5 0 R >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
                "<< /Length ${innholdBytes.size} >>\nstream\n$innhold\nendstream",
            )

        val ut = ByteArrayOutputStream()

        fun skriv(tekst: String) = ut.write(tekst.toByteArray(Charsets.ISO_8859_1))

        skriv("%PDF-1.4\n")
        val offsets =
            objekter.mapIndexed { indeks, body ->
                val offset = ut.size()
                skriv("${indeks + 1} 0 obj\n$body\nendobj\n")
                offset
            }
        val xrefOffset = ut.size()
        skriv("xref\n0 ${objekter.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { offset -> skriv("%010d 00000 n \n".format(offset)) }
        skriv("trailer\n<< /Size ${objekter.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF")
        return ut.toByteArray()
    }
}
