package no.nav.lydia.personopplysninger

import arrow.core.Either
import arrow.core.left
import arrow.core.right
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import no.nav.lydia.felles.Feil
import no.nav.lydia.ki.PersonvernKiService
import no.nav.lydia.ki.Personvernvurdering

const val MAKS_ANTALL_TEGN_I_PERSONOPPLYSNINGSSJEKK = 140

@Serializable
data class PersonopplysningssjekkDto(
    val tekst: String,
)

@Serializable
enum class KiStatus {
    FLAGGET,
    IKKE_FLAGGET,
    STOPPET_AV_INNHOLDSFILTER,
    IKKE_VURDERT_AV_KI,
}

@Serializable
data class PersonopplysningssjekkResultatDto(
    val kanInneholdePersonopplysninger: Boolean,
    val inneholderTall: Boolean,
    val inneholderEpost: Boolean,
    val kiStatus: KiStatus,
)

object PersonopplysningssjekkFeil {
    val `for lang tekst` =
        Feil(
            feilmelding = "Teksten kan ikke være lengre enn $MAKS_ANTALL_TEGN_I_PERSONOPPLYSNINGSSJEKK tegn",
            httpStatusCode = HttpStatusCode.BadRequest,
        )
}

class Personopplysningssjekk(
    private val personvernKiService: PersonvernKiService,
) {
    suspend fun sjekk(tekst: String): Either<Feil, PersonopplysningssjekkResultatDto> {
        if (tekst.length > MAKS_ANTALL_TEGN_I_PERSONOPPLYSNINGSSJEKK) {
            return PersonopplysningssjekkFeil.`for lang tekst`.left()
        }

        val inneholderTall = PersondataFilter.inneholderTall(tekst)
        val inneholderEpost = PersondataFilter.inneholderEpost(tekst)
        val filtrertTekst = PersondataFilter.filtrerUtPersonsensitiveData(tekst)

        if (filtrertTekst.isBlank()) {
            return PersonopplysningssjekkResultatDto(
                kanInneholdePersonopplysninger = inneholderTall || inneholderEpost,
                inneholderTall = inneholderTall,
                inneholderEpost = inneholderEpost,
                kiStatus = KiStatus.IKKE_VURDERT_AV_KI,
            ).right()
        }

        return personvernKiService.vurderPersonvern(filtrertTekst).map { vurdering ->
            PersonopplysningssjekkResultatDto(
                kanInneholdePersonopplysninger = vurdering.erFlagget() || inneholderTall || inneholderEpost,
                inneholderTall = inneholderTall,
                inneholderEpost = inneholderEpost,
                kiStatus = vurdering.tilKiStatus(),
            )
        }
    }

    private fun Personvernvurdering.tilKiStatus() =
        when {
            erPersonvernflagget() -> KiStatus.FLAGGET
            stoppetAvInnholdsfilter -> KiStatus.STOPPET_AV_INNHOLDSFILTER
            else -> KiStatus.IKKE_FLAGGET
        }
}
