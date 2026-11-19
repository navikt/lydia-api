package no.nav.lydia.container.personopplysninger

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import no.nav.lydia.api.v1.NY_FLYT_API_PATH
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.aktivSamarbeidsperiode
import no.nav.lydia.helper.SakHelper.Companion.leggTilFolger
import no.nav.lydia.helper.TestContainerHelper.Companion.applikasjon
import no.nav.lydia.helper.TestContainerHelper.Companion.authContainerHelper
import no.nav.lydia.helper.TestContainerHelper.Companion.performPost
import no.nav.lydia.helper.VirksomhetHelper.Companion.lastInnNyVirksomhet
import no.nav.lydia.helper.responseString
import no.nav.lydia.helper.statuskode
import no.nav.lydia.helper.tilSingelRespons
import no.nav.lydia.personopplysninger.KiStatus
import no.nav.lydia.personopplysninger.MAKS_ANTALL_TEGN_I_PERSONOPPLYSNINGSSJEKK
import no.nav.lydia.personopplysninger.PersonopplysningssjekkDto
import no.nav.lydia.personopplysninger.PersonopplysningssjekkResultatDto
import no.nav.lydia.samarbeidsperiode.IASakDto
import kotlin.test.Test

class PersonopplysningssjekkApiTest {
    companion object {
        private val sakEidAvSaksbehandler1: IASakDto by lazy {
            aktivSamarbeidsperiode(
                token = authContainerHelper.saksbehandler1.token,
                følgerToken = null,
            )
        }
    }

    private fun sjekk(
        tekst: String,
        token: String = authContainerHelper.saksbehandler1.token,
        orgnummer: String = sakEidAvSaksbehandler1.orgnr,
        saksnummer: String = sakEidAvSaksbehandler1.saksnummer,
    ) = applikasjon.performPost(
        "$NY_FLYT_API_PATH/virksomhet/$orgnummer/samarbeidsperiode/$saksnummer/personopplysningssjekk",
    )
        .authentication().bearer(token)
        .jsonBody(Json.encodeToString(PersonopplysningssjekkDto(tekst = tekst)))

    @Test
    fun `skal gi treff på tall og e-post`() {
        val respons = sjekk("Ring 12345678 eller send til ola@firma.no").tilSingelRespons<PersonopplysningssjekkResultatDto>()

        respons.statuskode() shouldBe HttpStatusCode.OK.value
        respons.third.get() shouldBe PersonopplysningssjekkResultatDto(
            kanInneholdePersonopplysninger = true,
            inneholderTall = true,
            inneholderEpost = true,
            kiStatus = KiStatus.IKKE_FLAGGET,
        )
    }

    @Test
    fun `skal ikke gi treff på tekst uten tall, e-post eller personopplysninger`() {
        val respons = sjekk("Redusere sykefraværet i virksomheten").tilSingelRespons<PersonopplysningssjekkResultatDto>()

        respons.third.get() shouldBe PersonopplysningssjekkResultatDto(
            kanInneholdePersonopplysninger = false,
            inneholderTall = false,
            inneholderEpost = false,
            kiStatus = KiStatus.IKKE_FLAGGET,
        )
    }

    // kall mot api, men så går KI-kallet til wiremock
    @Test
    fun `skal flagge tekst når KI finner personopplysninger som regex ikke fanger`() {
        val respons = sjekk("Ola har depresjon som fører til sykefravær").tilSingelRespons<PersonopplysningssjekkResultatDto>()

        respons.statuskode() shouldBe HttpStatusCode.OK.value
        respons.third.get() shouldBe PersonopplysningssjekkResultatDto(
            kanInneholdePersonopplysninger = true,
            inneholderTall = false,
            inneholderEpost = false,
            kiStatus = KiStatus.FLAGGET,
        )
    }

    @Test
    fun `skal flagge uten å kalle KI når teksten er tom etter filtrering`() {
        val respons = sjekk("12345678901").tilSingelRespons<PersonopplysningssjekkResultatDto>()

        respons.statuskode() shouldBe HttpStatusCode.OK.value
        respons.third.get() shouldBe PersonopplysningssjekkResultatDto(
            kanInneholdePersonopplysninger = true,
            inneholderTall = true,
            inneholderEpost = false,
            kiStatus = KiStatus.IKKE_VURDERT_AV_KI,
        )
    }

    @Test
    fun `skal flagge tekst når innholdsfilteret til KI slår til`() {
        val respons = sjekk("KI_INNHOLDSFILTER").tilSingelRespons<PersonopplysningssjekkResultatDto>()

        respons.statuskode() shouldBe HttpStatusCode.OK.value
        respons.third.get().kanInneholdePersonopplysninger shouldBe true
        respons.third.get().kiStatus shouldBe KiStatus.FLAGGET
    }

    @Test
    fun `skal flagge tekst når KI stopper den av sikkerhetsfilter`() {
        val respons = sjekk("KI_SAFETY").tilSingelRespons<PersonopplysningssjekkResultatDto>()

        respons.statuskode() shouldBe HttpStatusCode.OK.value
        respons.third.get().kanInneholdePersonopplysninger shouldBe true
        respons.third.get().kiStatus shouldBe KiStatus.STOPPET_AV_INNHOLDSFILTER
    }

    @Test
    fun `skal gi feil når KI svarer med serverfeil`() {
        sjekk("KI_FEIL_500").responseString()
            .statuskode() shouldBe HttpStatusCode.InternalServerError.value
    }

    @Test
    fun `skal gi feil når KI svarer med for mange forespørsler`() {
        sjekk("KI_FEIL_429").responseString()
            .statuskode() shouldBe HttpStatusCode.InternalServerError.value
    }

    @Test
    fun `skal gi feil når KI gir ufullstendig svar`() {
        sjekk("KI_UFULLSTENDIG").responseString()
            .statuskode() shouldBe HttpStatusCode.InternalServerError.value
    }

    @Test
    fun `skal gi feil når KI avslår å vurdere teksten`() {
        sjekk("KI_AVSLAG").responseString()
            .statuskode() shouldBe HttpStatusCode.InternalServerError.value
    }

    @Test
    fun `skal ikke svare med teksten som ble sjekket`() {
        val body = sjekk("Kontakt ola@firma.no på 12345678").responseString().third.get()

        body shouldNotContain "ola@firma.no"
        body shouldNotContain "12345678"
        body shouldNotContain "begrunnelse"
    }

    @Test
    fun `skal avvise for lang tekst`() {
        sjekk("a".repeat(MAKS_ANTALL_TEGN_I_PERSONOPPLYSNINGSSJEKK + 1)).responseString()
            .statuskode() shouldBe HttpStatusCode.BadRequest.value
    }

    @Test
    fun `skal godta tekst med maks lengde`() {
        sjekk("a".repeat(MAKS_ANTALL_TEGN_I_PERSONOPPLYSNINGSSJEKK)).responseString()
            .statuskode() shouldBe HttpStatusCode.OK.value
    }

    @Test
    fun `følger av sak skal kunne sjekke tekst`() {
        val sak = aktivSamarbeidsperiode(
            token = authContainerHelper.superbruker1.token,
            følgerToken = null,
        ).leggTilFolger(authContainerHelper.saksbehandler2.token)

        sjekk(
            tekst = "Mål",
            token = authContainerHelper.saksbehandler2.token,
            orgnummer = sak.orgnr,
            saksnummer = sak.saksnummer,
        ).responseString().statuskode() shouldBe HttpStatusCode.OK.value
    }

    @Test
    fun `saksbehandler som verken er eier eller følger av sak skal ikke kunne sjekke tekst`() {
        sjekk("Mål", token = authContainerHelper.saksbehandler2.token).responseString()
            .statuskode() shouldBe HttpStatusCode.Forbidden.value
    }

    @Test
    fun `superbruker som verken er eier eller følger av sak skal ikke kunne sjekke tekst`() {
        sjekk("Mål", token = authContainerHelper.superbruker1.token).responseString()
            .statuskode() shouldBe HttpStatusCode.Forbidden.value
    }

    @Test
    fun `skal avvise når orgnummer ikke hører til saken`() {
        sjekk("Mål", orgnummer = lastInnNyVirksomhet().orgnr).responseString()
            .statuskode() shouldBe HttpStatusCode.BadRequest.value
    }

    @Test
    fun `skal avvise når saken ikke finnes`() {
        sjekk("Mål", saksnummer = "finnes-ikke").responseString()
            .statuskode() shouldBe HttpStatusCode.BadRequest.value
    }

    @Test
    fun `lesebruker skal ikke kunne sjekke tekst`() {
        sjekk("Mål", token = authContainerHelper.lesebruker.token).responseString()
            .statuskode() shouldBe HttpStatusCode.Forbidden.value
    }

    @Test
    fun `bruker uten tilgangsrolle skal ikke kunne sjekke tekst`() {
        sjekk("Mål", token = authContainerHelper.brukerUtenTilgangsrolle.token).responseString()
            .statuskode() shouldBe HttpStatusCode.Forbidden.value
    }
}
