package no.nav.lydia.ki

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

enum class SærligKategori {
    HELSE,
    SEKSUELL_LEGNING,
    ETNISITET,
    RELIGION,
    FAGFORENINGSMEDLEMSKAP,
    POLITISK_OPPFATNING,
}

@Serializable
data class Personvernvurdering(
    val identifiserbarEnkeltperson: Boolean,
    val særligeKategorier: List<SærligKategori>,
    val begrunnelse: String,
    // Ikke en del av schemaet, så modellen setter den aldri. Settes av klienten når KI-leverandøren stopper teksten.
    val stoppetAvInnholdsfilter: Boolean = false,
    // Ikke en del av schemaet. Settes når KI-leverandøren stopper teksten fordi den inneholder sensitive personopplysninger.
    val stoppetSomPersonopplysning: Boolean = false,
) {
    fun erPersonvernflagget() = identifiserbarEnkeltperson || særligeKategorier.isNotEmpty() || stoppetSomPersonopplysning

    fun erFlagget() = erPersonvernflagget() || stoppetAvInnholdsfilter
}

internal val personvernSchema: JsonObject =
    Json
        .parseToJsonElement(
            """
            {
              "type": "object",
              "properties": {
                "identifiserbarEnkeltperson": { "type": "boolean" },
                "særligeKategorier": {
                  "type": "array",
                  "items": {
                    "type": "string",
                    "enum": [${SærligKategori.entries.joinToString(", ") { "\"${it.name}\"" }}]
                  }
                },
                "begrunnelse": { "type": "string" }
              },
              "required": [
                "identifiserbarEnkeltperson",
                "særligeKategorier",
                "begrunnelse"
              ],
              "additionalProperties": false
            }
            """.trimIndent(),
        ).jsonObject
