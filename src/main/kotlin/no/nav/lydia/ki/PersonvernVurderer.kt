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
                    is GeminiResultat.Blokkert -> vurderingAvStoppetTekst(resultat).right()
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

    // Bare sensitive personopplysninger er et personvernproblem, andre stopp er innholdsfilter. Personvernvurdering.erFlagget lukker begge ved feil.
    private fun vurderingAvStoppetTekst(stoppet: GeminiResultat.Blokkert) =
        Personvernvurdering(
            identifiserbarEnkeltperson = false,
            helseopplysningOmEnkeltperson = false,
            personvernflagget = stoppet.erSensitivPersonopplysning,
            begrunnelse = "Teksten ble stoppet av KI-leverandøren (${stoppet.årsak}). Den kan derfor ikke vurderes av KI.",
            stoppetAvInnholdsfilter = true,
        )
}
