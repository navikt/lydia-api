package no.nav.lydia.ki.gcp

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.left
import arrow.core.right
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import no.nav.lydia.Gemini
import no.nav.lydia.felles.Feil
import no.nav.lydia.ki.KiFeil
import org.slf4j.LoggerFactory

sealed interface GeminiResultat {
    data class Svar(
        val tekst: String,
    ) : GeminiResultat

    data class Blokkert(
        val årsak: String,
        val erSensitivPersonopplysning: Boolean,
    ) : GeminiResultat
}

class GeminiKlient(
    config: Gemini,
    private val tokenProvider: GoogleTokenProvider,
) {
    companion object {
        private const val TIMEOUT_MS = 30_000L
        private const val MAKS_TOKENS = 4000
        private const val TENKENIVÅ = "MEDIUM"

        private const val SPII = "SPII"

        private val BLOKKERT = setOf("SAFETY", "BLOCKLIST", "PROHIBITED_CONTENT", SPII)
    }

    // Definiere hva som skal logges
    private val log = LoggerFactory.getLogger(this::class.java)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val httpClient = HttpClient(CIO) {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) { requestTimeoutMillis = TIMEOUT_MS }
        expectSuccess = false
    }

    private val url =
        "${config.endpoint.trimEnd('/')}/v1/projects/${config.project}/locations/${config.location}" +
            "/publishers/google/models/${config.model}:generateContent"

    suspend fun genererJson(
        systemInstruks: String,
        tekst: String,
        schema: JsonObject,
    ): Either<Feil, GeminiResultat> =
        Either
            .catch {
                httpClient.post(url) {
                    bearerAuth(tokenProvider.hentToken())
                    contentType(ContentType.Application.Json)
                    setBody(lagForespørsel(systemInstruks, tekst, schema))
                }
            }.mapLeft {
                // Logger bare typen feil, aldri teksten
                log.warn("Kall mot Gemini feilet: ${it::class.simpleName}")
                KiFeil.`kall mot KI feilet`
            }.flatMap { respons -> tolkRespons(respons) }

    private fun lagForespørsel(
        systemInstruks: String,
        tekst: String,
        schema: JsonObject,
    ) = GeminiForespørsel(
        systemInstruction = Innhold(parts = listOf(Del(text = systemInstruks))),
        contents = listOf(Innhold(role = "user", parts = listOf(Del(text = tekst)))),
        generationConfig = Genereringsoppsett(
            responseFormat = listOf(Svarformat(text = TekstFormat(mimeType = "APPLICATION_JSON", schema = schema))),
            maxOutputTokens = MAKS_TOKENS,
            thinkingConfig = Tenkeoppsett(thinkingLevel = TENKENIVÅ),
        ),
    )

    private suspend fun tolkRespons(respons: HttpResponse): Either<Feil, GeminiResultat> =
        when (respons.status) {
            HttpStatusCode.OK -> {
                Either
                    .catch { json.decodeFromString<GeminiSvar>(respons.bodyAsText()) }
                    .mapLeft { KiFeil.`ugyldig svar fra KI` }
                    .flatMap { it.tilResultat() }
            }

            HttpStatusCode.TooManyRequests -> {
                log.warn("Gemini svarte med 429 For mange forespørsler")
                KiFeil.`for mange forespørsler mot KI`.left()
            }

            else -> {
                log.warn("Gemini svarte med uventet status ${respons.status.value}")
                KiFeil.`kall mot KI feilet`.left()
            }
        }

    private fun GeminiSvar.tilResultat(): Either<Feil, GeminiResultat> {
        promptFeedback?.blockReason?.let {
            return GeminiResultat.Blokkert(årsak = it, erSensitivPersonopplysning = false).right()
        }

        val kandidat = candidates.firstOrNull() ?: return KiFeil.`ugyldig svar fra KI`.left()

        return when (val finishReason = kandidat.finishReason) {
            "STOP" -> {
                kandidat.content
                    ?.parts
                    ?.filterNot { it.thought == true }
                    ?.joinToString("") { it.text.orEmpty() }
                    ?.takeIf { it.isNotBlank() }
                    ?.let { GeminiResultat.Svar(tekst = it).right() }
                    ?: KiFeil.`ugyldig svar fra KI`.left()
            }

            in BLOKKERT -> {
                finishReason?.let { GeminiResultat.Blokkert(årsak = it, erSensitivPersonopplysning = it == SPII).right() }
                    ?: KiFeil.`ugyldig svar fra KI`.left()
            }

            // MAX_TOKENS og ukjente verdier
            else -> {
                log.warn("Gemini avsluttet med finishReason $finishReason")
                KiFeil.`ufullstendig svar fra KI`.left()
            }
        }
    }
}
