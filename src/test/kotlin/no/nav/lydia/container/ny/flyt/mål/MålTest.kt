package no.nav.lydia.container.ny.flyt.mål

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import no.nav.lydia.api.v1.NY_FLYT_API_PATH
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.aktivSamarbeidsperiode
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.avsluttSamarbeid
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.slettSamarbeidsplan
import no.nav.lydia.helper.PlanHelper.Companion.hentPlanResponse
import no.nav.lydia.helper.PlanHelper.Companion.opprettSamarbeidsplan
import no.nav.lydia.helper.TestContainerHelper.Companion.applikasjon
import no.nav.lydia.helper.TestContainerHelper.Companion.authContainerHelper
import no.nav.lydia.helper.TestContainerHelper.Companion.performGet
import no.nav.lydia.helper.TestContainerHelper.Companion.performPut
import no.nav.lydia.helper.TestContainerHelper.Companion.postgresContainerHelper
import no.nav.lydia.helper.hentAlleSamarbeid
import no.nav.lydia.helper.statuskode
import no.nav.lydia.helper.tilListeRespons
import no.nav.lydia.mål.MAKS_ANTALL_TEGN_I_SAMARBEIDSMÅL
import no.nav.lydia.mål.SamarbeidsmålDto
import no.nav.lydia.mål.SykefraværsmålDto
import no.nav.lydia.mål.Sykefraværsmåltype
import no.nav.lydia.samarbeid.IASamarbeid
import no.nav.lydia.samarbeid.IASamarbeidDto
import no.nav.lydia.samarbeidsperiode.IASakDto
import kotlin.test.Test

class MålTest {
    private val frist = LocalDate(2027, 6, 30)

    private fun sykefraværsmål(
        type: Sykefraværsmåltype = Sykefraværsmåltype.LANGTIDSFRAVÆR,
        nåværende: Double = 7.5,
        mål: Double = 5.25,
    ) = SykefraværsmålDto(type = type, nåværende = nåværende, mål = mål, frist = frist)

    private fun IASakDto.samarbeid() = hentAlleSamarbeid(token = authContainerHelper.superbruker1.token).first()

    private fun IASamarbeidDto.url(orgnr: String) = "$NY_FLYT_API_PATH/virksomhet/$orgnr/samarbeidsperiode/$saksnummer/samarbeid/$id/maal"

    private fun IASakDto.lagreSykefraværsmål(
        sykefraværsmål: List<SykefraværsmålDto>,
        token: String = authContainerHelper.saksbehandler1.token,
        samarbeid: IASamarbeidDto = samarbeid(),
    ) = applikasjon.performPut("${samarbeid.url(orgnr)}/sykefravaersmaal")
        .authentication().bearer(token)
        .jsonBody(Json.encodeToString(sykefraværsmål))
        .tilListeRespons<SykefraværsmålDto>()

    private fun IASakDto.lagreSamarbeidsmål(
        samarbeidsmål: List<SamarbeidsmålDto>,
        token: String = authContainerHelper.saksbehandler1.token,
        samarbeid: IASamarbeidDto = samarbeid(),
    ) = applikasjon.performPut("${samarbeid.url(orgnr)}/samarbeidsmaal")
        .authentication().bearer(token)
        .jsonBody(Json.encodeToString(samarbeidsmål))
        .tilListeRespons<SamarbeidsmålDto>()

    private fun IASakDto.hentSykefraværsmål(
        token: String = authContainerHelper.saksbehandler1.token,
        samarbeid: IASamarbeidDto = samarbeid(),
    ) = applikasjon.performGet("${samarbeid.url(orgnr)}/sykefravaersmaal")
        .authentication().bearer(token)
        .tilListeRespons<SykefraværsmålDto>()

    private fun IASakDto.hentSamarbeidsmål(
        token: String = authContainerHelper.saksbehandler1.token,
        samarbeid: IASamarbeidDto = samarbeid(),
    ) = applikasjon.performGet("${samarbeid.url(orgnr)}/samarbeidsmaal")
        .authentication().bearer(token)
        .tilListeRespons<SamarbeidsmålDto>()

    private fun List<SykefraværsmålDto>.utenId() = map { it.copy(id = null) }

    private data class Sporing(
        val opprettet: String,
        val sistEndret: String,
        val endretAv: String,
    )

    private fun sporing(sykefraværsmålId: Int?) =
        postgresContainerHelper.hentEnkelKolonne<String>(
            "SELECT concat_ws('|', opprettet, sist_endret, endret_av) FROM samarbeid_sykefravaersmaal WHERE id = $sykefraværsmålId",
        ).split("|").let { Sporing(opprettet = it[0], sistEndret = it[1], endretAv = it[2]) }

    private fun antallLagredeMål(samarbeidId: Int): Int =
        postgresContainerHelper.hentEnkelKolonne<Long>(
            """
            SELECT (SELECT count(*) FROM samarbeid_sykefravaersmaal WHERE ia_prosess = $samarbeidId)
                 + (SELECT count(*) FROM samarbeid_maal WHERE ia_prosess = $samarbeidId)
            """.trimIndent(),
        ).toInt()

    @Test
    fun `lagring av mål returnerer og lagrer målene uten å opprette plan`() {
        val sak = aktivSamarbeidsperiode()
        sak.hentSykefraværsmål().third.get() shouldBe emptyList()
        sak.hentSamarbeidsmål().third.get() shouldBe emptyList()

        val sykefraværsmålRespons = sak.lagreSykefraværsmål(listOf(sykefraværsmål()))
        val samarbeidsmålRespons = sak.lagreSamarbeidsmål(
            listOf(SamarbeidsmålDto(mål = "  Bedre dialog mellom leder og ansatte  ", lagretMedKiAdvarsel = true)),
        )

        sykefraværsmålRespons.statuskode() shouldBe HttpStatusCode.OK.value
        samarbeidsmålRespons.statuskode() shouldBe HttpStatusCode.OK.value
        val lagredeSykefraværsmål = sykefraværsmålRespons.third.get()
        val lagredeSamarbeidsmål = samarbeidsmålRespons.third.get()
        lagredeSykefraværsmål.utenId() shouldBe listOf(sykefraværsmål())
        lagredeSamarbeidsmål shouldHaveSize 1
        lagredeSamarbeidsmål.first().mål shouldBe "Bedre dialog mellom leder og ansatte"
        lagredeSamarbeidsmål.first().lagretMedKiAdvarsel shouldBe true
        sak.hentSykefraværsmål().third.get() shouldBe lagredeSykefraværsmål
        sak.hentSamarbeidsmål().third.get() shouldBe lagredeSamarbeidsmål

        sak.hentPlanResponse(samarbeidId = sak.samarbeid().id).statuskode() shouldBe HttpStatusCode.NotFound.value
    }

    @Test
    fun `ny lagring oppdaterer, legger til og fjerner mål`() {
        val sak = aktivSamarbeidsperiode()
        val førsteSykefraværsmål = sak.lagreSykefraværsmål(
            listOf(
                sykefraværsmål(type = Sykefraværsmåltype.LANGTIDSFRAVÆR),
                sykefraværsmål(type = Sykefraværsmåltype.KORTTIDSFRAVÆR),
            ),
        ).third.get()
        val førsteSamarbeidsmål = sak.lagreSamarbeidsmål(
            listOf(SamarbeidsmålDto(mål = "Mål A"), SamarbeidsmålDto(mål = "Mål B")),
        ).third.get()
        val målA = førsteSamarbeidsmål.first { it.mål == "Mål A" }
        val korttid = førsteSykefraværsmål.first { it.type == Sykefraværsmåltype.KORTTIDSFRAVÆR }

        val andreSykefraværsmål = sak.lagreSykefraværsmål(listOf(korttid.copy(mål = 2.0))).third.get()
        val andreSamarbeidsmål = sak.lagreSamarbeidsmål(
            listOf(målA.copy(mål = "Mål A endret"), SamarbeidsmålDto(mål = "Mål C")),
        ).third.get()

        andreSykefraværsmål shouldBe listOf(korttid.copy(mål = 2.0))
        andreSamarbeidsmål.map { it.mål } shouldBe listOf("Mål A endret", "Mål C")
        andreSamarbeidsmål.first().id shouldBe målA.id
    }

    @Test
    fun `sykefraværsmål beholder rekkefølgen de ble lagret i`() {
        val sak = aktivSamarbeidsperiode()
        val rekkefølge = listOf(
            Sykefraværsmåltype.TAPTE_DAGSVERK,
            Sykefraværsmåltype.EGENMELDT_FRAVÆR,
            Sykefraværsmåltype.LEGEMELDT_FRAVÆR,
            Sykefraværsmåltype.KORTTIDSFRAVÆR,
        )
        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(rekkefølge.map { sykefraværsmål(type = it) }).third.get()

        sak.hentSykefraværsmål().third.get().map { it.type } shouldBe rekkefølge

        val endret = listOf(lagredeSykefraværsmål[0].copy(mål = 1.0)) + lagredeSykefraværsmål.drop(2) + sykefraværsmål(type = Sykefraværsmåltype.EGENMELDT_FRAVÆR)
        sak.lagreSykefraværsmål(endret)

        sak.hentSykefraværsmål().third.get().map { it.type } shouldBe listOf(
            Sykefraværsmåltype.TAPTE_DAGSVERK,
            Sykefraværsmåltype.LEGEMELDT_FRAVÆR,
            Sykefraværsmåltype.KORTTIDSFRAVÆR,
            Sykefraværsmåltype.EGENMELDT_FRAVÆR,
        )
    }

    @Test
    fun `sykefraværsmål beholder opprettet og sporer hvem som endret sist`() {
        val sak = aktivSamarbeidsperiode()
        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(
            listOf(sykefraværsmål(type = Sykefraværsmåltype.LANGTIDSFRAVÆR), sykefraværsmål(type = Sykefraværsmåltype.KORTTIDSFRAVÆR)),
        ).third.get()
        val (uendret, endret) = lagredeSykefraværsmål
        val førUendret = sporing(uendret.id)
        val førEndret = sporing(endret.id)

        sak.lagreSykefraværsmål(
            listOf(uendret, endret.copy(mål = 1.0)),
            token = authContainerHelper.superbruker1.token,
        ).statuskode() shouldBe HttpStatusCode.OK.value

        sporing(uendret.id) shouldBe førUendret
        sporing(endret.id).opprettet shouldBe førEndret.opprettet
        sporing(endret.id).sistEndret shouldNotBe førEndret.sistEndret
        sporing(endret.id).endretAv shouldBe authContainerHelper.superbruker1.navIdent
    }

    @Test
    fun `skal avvise ukjent id og endret type på sykefraværsmål`() {
        val sak = aktivSamarbeidsperiode()
        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(listOf(sykefraværsmål())).third.get()
        val mål = lagredeSykefraværsmål.single()

        sak.lagreSykefraværsmål(
            listOf(mål.copy(type = Sykefraværsmåltype.KORTTIDSFRAVÆR)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSykefraværsmål(
            listOf(sykefraværsmål().copy(id = Int.MAX_VALUE)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSykefraværsmål(
            listOf(mål, sykefraværsmål(type = Sykefraværsmåltype.KORTTIDSFRAVÆR).copy(id = mål.id)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value

        val annenSak = aktivSamarbeidsperiode()
        val målIAnnetSamarbeid = annenSak.lagreSykefraværsmål(listOf(sykefraværsmål(mål = 3.0))).third.get().single()
        sak.lagreSykefraværsmål(
            listOf(målIAnnetSamarbeid.copy(mål = 1.0)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value

        sak.hentSykefraværsmål().third.get() shouldBe lagredeSykefraværsmål
        annenSak.hentSykefraværsmål().third.get() shouldBe listOf(målIAnnetSamarbeid)
    }

    @Test
    fun `skal avvise ugyldige mål`() {
        val sak = aktivSamarbeidsperiode()

        sak.lagreSykefraværsmål(
            listOf(sykefraværsmål(), sykefraværsmål()),
        ).statuskode() shouldBe HttpStatusCode.Conflict.value
        sak.lagreSykefraværsmål(
            listOf(sykefraværsmål(nåværende = 100.5)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSykefraværsmål(
            listOf(sykefraværsmål(mål = -1.0)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSykefraværsmål(
            listOf(sykefraværsmål(nåværende = 6.123)),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSamarbeidsmål(
            listOf(SamarbeidsmålDto(mål = "   ")),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSamarbeidsmål(
            listOf(SamarbeidsmålDto(mål = "a".repeat(MAKS_ANTALL_TEGN_I_SAMARBEIDSMÅL + 1))),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.lagreSamarbeidsmål(
            listOf(SamarbeidsmålDto(id = Int.MAX_VALUE, mål = "Ukjent")),
        ).statuskode() shouldBe HttpStatusCode.BadRequest.value

        sak.hentSykefraværsmål().third.get() shouldBe emptyList()
        sak.hentSamarbeidsmål().third.get() shouldBe emptyList()
    }

    @Test
    fun `tapte dagsverk kan være over 100`() {
        val sak = aktivSamarbeidsperiode()
        val dagsverk = sykefraværsmål(type = Sykefraværsmåltype.TAPTE_DAGSVERK, nåværende = 1250.0, mål = 900.25)

        sak.lagreSykefraværsmål(listOf(dagsverk)).third.get().utenId() shouldBe listOf(dagsverk)
    }

    @Test
    fun `sletting av plan beholder målene`() {
        val sak = aktivSamarbeidsperiode()
        val samarbeid = sak.samarbeid()
        val plan = samarbeid.opprettSamarbeidsplan(orgnr = sak.orgnr)
        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(listOf(sykefraværsmål())).third.get()
        val lagredeSamarbeidsmål = sak.lagreSamarbeidsmål(listOf(SamarbeidsmålDto(mål = "Mål A"))).third.get()

        samarbeid.slettSamarbeidsplan(orgnr = sak.orgnr, planId = plan.id)

        antallLagredeMål(samarbeid.id) shouldBe 2
        sak.hentSykefraværsmål().third.get() shouldBe lagredeSykefraværsmål
        sak.hentSamarbeidsmål().third.get() shouldBe lagredeSamarbeidsmål
    }

    @Test
    fun `mål kan ikke endres etter at samarbeidet er fullført`() {
        val sak = aktivSamarbeidsperiode()
        sak.samarbeid().opprettSamarbeidsplan(orgnr = sak.orgnr)
        sak.lagreSykefraværsmål(listOf(sykefraværsmål())).statuskode() shouldBe HttpStatusCode.OK.value

        sak.samarbeid().avsluttSamarbeid(orgnr = sak.orgnr, avslutningsType = IASamarbeid.Status.FULLFØRT)

        sak.lagreSykefraværsmål(emptyList()).statuskode() shouldBe HttpStatusCode.Conflict.value
        sak.lagreSamarbeidsmål(emptyList()).statuskode() shouldBe HttpStatusCode.Conflict.value
    }

    @Test
    fun `tilgangskontroll for mål i samarbeidet`() {
        val sak = aktivSamarbeidsperiode()
        val mål = listOf(sykefraværsmål())

        sak.lagreSykefraværsmål(mål, token = authContainerHelper.lesebruker.token).statuskode() shouldBe HttpStatusCode.Forbidden.value
        sak.lagreSykefraværsmål(mål, token = authContainerHelper.saksbehandler2.token).statuskode() shouldBe HttpStatusCode.Forbidden.value

        val annenSak = aktivSamarbeidsperiode(følgerToken = null)
        annenSak.lagreSykefraværsmål(mål).statuskode() shouldBe HttpStatusCode.Forbidden.value
        val samarbeidIAnnenSak = annenSak.samarbeid().copy(saksnummer = sak.saksnummer)
        sak.lagreSykefraværsmål(mål, samarbeid = samarbeidIAnnenSak).statuskode() shouldBe HttpStatusCode.BadRequest.value
        applikasjon.performPut("${sak.samarbeid().url(orgnr = annenSak.orgnr)}/sykefravaersmaal")
            .authentication().bearer(authContainerHelper.saksbehandler1.token)
            .jsonBody(Json.encodeToString(mål))
            .tilListeRespons<SykefraværsmålDto>()
            .statuskode() shouldBe HttpStatusCode.BadRequest.value
    }

    @Test
    fun `lagring av sykefraværsmål endrer ikke mål for samarbeidet`() {
        val sak = aktivSamarbeidsperiode()
        val lagredeSamarbeidsmål = sak.lagreSamarbeidsmål(listOf(SamarbeidsmålDto(mål = "Bedre dialog"))).third.get()

        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(listOf(sykefraværsmål())).third.get()

        lagredeSykefraværsmål.utenId() shouldBe listOf(sykefraværsmål())
        sak.hentSykefraværsmål().third.get() shouldBe lagredeSykefraværsmål
        sak.hentSamarbeidsmål().third.get() shouldBe lagredeSamarbeidsmål
    }

    @Test
    fun `lagring av mål for samarbeidet endrer ikke sykefraværsmål`() {
        val sak = aktivSamarbeidsperiode()
        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(listOf(sykefraværsmål())).third.get()

        val lagredeSamarbeidsmål = sak.lagreSamarbeidsmål(listOf(SamarbeidsmålDto(mål = "  Bedre dialog  "))).third.get()

        lagredeSamarbeidsmål.map { it.mål } shouldBe listOf("Bedre dialog")
        sak.hentSamarbeidsmål().third.get() shouldBe lagredeSamarbeidsmål
        sak.hentSykefraværsmål().third.get() shouldBe lagredeSykefraværsmål
    }

    @Test
    fun `saksbehandlere og superbrukere kan hente mål for samarbeidet`() {
        val sak = aktivSamarbeidsperiode()
        val lagredeSamarbeidsmål = sak.lagreSamarbeidsmål(listOf(SamarbeidsmålDto(mål = "Bedre dialog"))).third.get()
        val eier = authContainerHelper.superbruker1.token
        val følger = authContainerHelper.saksbehandler1.token

        sak.hentSamarbeidsmål(token = eier).third.get() shouldBe lagredeSamarbeidsmål
        sak.hentSamarbeidsmål(token = følger).third.get() shouldBe lagredeSamarbeidsmål
        sak.hentSamarbeidsmål(token = authContainerHelper.saksbehandler2.token).third.get() shouldBe lagredeSamarbeidsmål
        sak.hentSamarbeidsmål(token = authContainerHelper.superbruker2.token).third.get() shouldBe lagredeSamarbeidsmål
        sak.hentSamarbeidsmål(token = authContainerHelper.lesebruker.token).statuskode() shouldBe HttpStatusCode.Forbidden.value
    }

    @Test
    fun `alle med lesetilgang kan hente sykefraværsmål`() {
        val sak = aktivSamarbeidsperiode()
        val lagredeSykefraværsmål = sak.lagreSykefraværsmål(listOf(sykefraværsmål())).third.get()

        sak.hentSykefraværsmål(token = authContainerHelper.saksbehandler2.token).third.get() shouldBe lagredeSykefraværsmål
        sak.hentSykefraværsmål(token = authContainerHelper.lesebruker.token).third.get() shouldBe lagredeSykefraværsmål
    }

    @Test
    fun `lesebruker som følger saken kan ikke hente mål for samarbeidet`() {
        val lesebruker = authContainerHelper.lesebruker.token
        val sak = aktivSamarbeidsperiode(følgerToken = lesebruker)

        sak.hentSamarbeidsmål(token = lesebruker).statuskode() shouldBe HttpStatusCode.Forbidden.value
        sak.hentSykefraværsmål(token = lesebruker).statuskode() shouldBe HttpStatusCode.OK.value
    }

    @Test
    fun `bare eier og følger kan redigere mål for samarbeidet`() {
        val sak = aktivSamarbeidsperiode()
        val mål = listOf(SamarbeidsmålDto(mål = "Bedre dialog"))
        val eier = authContainerHelper.superbruker1.token
        val følger = authContainerHelper.saksbehandler1.token

        sak.lagreSamarbeidsmål(mål, token = eier).statuskode() shouldBe HttpStatusCode.OK.value
        sak.lagreSamarbeidsmål(mål, token = følger).statuskode() shouldBe HttpStatusCode.OK.value
        sak.lagreSamarbeidsmål(mål, token = authContainerHelper.saksbehandler2.token).statuskode() shouldBe HttpStatusCode.Forbidden.value
        sak.lagreSamarbeidsmål(mål, token = authContainerHelper.superbruker2.token).statuskode() shouldBe HttpStatusCode.Forbidden.value
        sak.lagreSamarbeidsmål(mål, token = authContainerHelper.lesebruker.token).statuskode() shouldBe HttpStatusCode.Forbidden.value
    }

    @Test
    fun `lesebruker som følger saken kan ikke redigere mål for samarbeidet`() {
        val lesebruker = authContainerHelper.lesebruker.token
        val sak = aktivSamarbeidsperiode(følgerToken = lesebruker)

        sak.lagreSamarbeidsmål(listOf(SamarbeidsmålDto(mål = "Bedre dialog")), token = lesebruker).statuskode() shouldBe HttpStatusCode.Forbidden.value
    }

    @Test
    fun `henting per måltype avviser samarbeid fra en annen sak`() {
        val sak = aktivSamarbeidsperiode()
        val samarbeidIAnnenSak = aktivSamarbeidsperiode().samarbeid().copy(saksnummer = sak.saksnummer)

        sak.hentSykefraværsmål(samarbeid = samarbeidIAnnenSak).statuskode() shouldBe HttpStatusCode.BadRequest.value
        sak.hentSamarbeidsmål(samarbeid = samarbeidIAnnenSak).statuskode() shouldBe HttpStatusCode.BadRequest.value
    }
}
