package no.nav.lydia.ki.gcp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

//TODO Burde vi bruke @SerialName for norske navn?

@Serializable
internal data class Del(
    val text: String? = null,
    val thought: Boolean? = null,
)

@Serializable
internal data class Innhold(
    val role: String? = null,
    val parts: List<Del> = emptyList(),
)

@Serializable
internal data class Tenkeoppsett(
    val thinkingLevel: String,
)

@Serializable
internal data class TekstFormat(
    val mimeType: String,
    val schema: JsonObject,
)

@Serializable
internal data class Svarformat(
    val text: TekstFormat,
)

@Serializable
internal data class Genereringsoppsett(
    val responseFormat: List<Svarformat>,
    val maxOutputTokens: Int,
    val thinkingConfig: Tenkeoppsett,
)

@Serializable
internal data class GeminiForespørsel(
    val systemInstruction: Innhold,
    val contents: List<Innhold>,
    val generationConfig: Genereringsoppsett,
)

@Serializable
internal data class GeminiSvar(
    val candidates: List<Kandidat> = emptyList(),
    val promptFeedback: Tilbakemelding? = null,
)

@Serializable
internal data class Kandidat(
    val content: Innhold? = null,
    val finishReason: String? = null,
)

// Settes når Google stopper selve forespørselen før modellen svarer
@Serializable
internal data class Tilbakemelding(
    val blockReason: String? = null,
)
