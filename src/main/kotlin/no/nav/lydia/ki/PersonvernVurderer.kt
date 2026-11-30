package no.nav.lydia.ki

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.right
import kotlinx.serialization.json.Json
import no.nav.lydia.felles.Feil
import no.nav.lydia.ki.gcp.GeminiKlient
import no.nav.lydia.ki.gcp.GeminiResultat
import org.slf4j.LoggerFactory

class PersonvernVurderer(
    private val geminiKlient: GeminiKlient,
) {
    private val log = LoggerFactory.getLogger(this::class.java)

    suspend fun vurderPersonvern(filtrertTekst: String): Either<Feil, Personvernvurdering> =
        systemMelding()
            .flatMap { systemMelding -> geminiKlient.genererJson(systemMelding, filtrertTekst, personvernSchema) }
            .flatMap { resultat ->
                when (resultat) {
                    is GeminiResultat.Svar -> tilPersonvernvurdering(resultat.tekst)
                    is GeminiResultat.Blokkert -> blokkertVurdering(resultat.årsak).right()
                }
            }

    // Hashen sjekkes per forespørsel. En feil hash gir 500 fra KI-sjekken, men stopper ikke oppstarten av appen.
    private fun systemMelding(): Either<Feil, String> =
        Either
            .catch { PersonvernPrompt.systemMelding() }
            .mapLeft {
                log.error("Ugyldig hash for personvernprompten. KI-sjekken svarer med 500 til HASH er rettet.")
                KiFeil.`ugyldig systemprompt`
            }

    private fun tilPersonvernvurdering(tekst: String): Either<Feil, Personvernvurdering> =
        Either
            .catch { Json.decodeFromString<Personvernvurdering>(tekst) }
            .mapLeft { KiFeil.`ugyldig svar fra KI` }

    // Lukket ved feil: tekst som Google stopper, regnes som flagget, slik innholdsfilteret i Azure gjør i dag
    // TODO: burde kanskje være eget flagg for når innholdsfilter stopper det. Altså burde ikke sette personvernvurdering til true, men heller at det har blitt stoppet av innholdsfilter.
    private fun blokkertVurdering(årsak: String) =
        Personvernvurdering(
            identifiserbarEnkeltperson = false,
            helseopplysningOmEnkeltperson = false,
            personvernflagget = true,
            begrunnelse = "Teksten ble stoppet av KI-leverandøren ($årsak). Den kan derfor ikke vurderes av KI.",
            stoppetAvInnholdsfilter = true,
        )
}
