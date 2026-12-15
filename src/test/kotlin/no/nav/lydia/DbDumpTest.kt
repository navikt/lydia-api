package no.nav.lydia

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.serialization.json.Json
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.aktivSamarbeidsperiode
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.fullførSamarbeidsperiode
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.opprettOgFullførSamarbeidsperiode
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.opprettSamarbeid
import no.nav.lydia.container.ny.flyt.NyFlytTestUtils.Companion.vurderVirksomhet
import no.nav.lydia.dokumentpublisering.DokumentPubliseringDto
import no.nav.lydia.helper.DokumentPubliseringHelper
import no.nav.lydia.helper.DokumentPubliseringHelper.Companion.sendKvittering
import no.nav.lydia.helper.IASakSpørreundersøkelseHelper
import no.nav.lydia.helper.IASakSpørreundersøkelseHelper.Companion.fullfør
import no.nav.lydia.helper.IASakSpørreundersøkelseHelper.Companion.opprettBehovsvurdering
import no.nav.lydia.helper.IASakSpørreundersøkelseHelper.Companion.opprettEvaluering
import no.nav.lydia.helper.IASakSpørreundersøkelseHelper.Companion.opprettKartlegging
import no.nav.lydia.helper.IASakSpørreundersøkelseHelper.Companion.start
import no.nav.lydia.helper.PlanHelper.Companion.hentPlan
import no.nav.lydia.helper.PlanHelper.Companion.hentPlanMal
import no.nav.lydia.helper.PlanHelper.Companion.inkluderAlt
import no.nav.lydia.helper.PlanHelper.Companion.opprettEnPlan
import no.nav.lydia.helper.PlanHelper.Companion.opprettSamarbeidsplan
import no.nav.lydia.helper.SakHelper.Companion.bliEier
import no.nav.lydia.helper.SakHelper.Companion.leggTilFolger
import no.nav.lydia.helper.SakHelper.Companion.oppdaterHendelsesTidspunkter
import no.nav.lydia.helper.TestContainerHelper.Companion.authContainerHelper
import no.nav.lydia.helper.TestContainerHelper.Companion.kafkaContainerHelper
import no.nav.lydia.helper.TestContainerHelper.Companion.postgresContainerHelper
import no.nav.lydia.helper.TestVirksomhet
import no.nav.lydia.helper.VirksomhetHelper
import no.nav.lydia.helper.VirksomhetHelper.Companion.lastInnNyVirksomhet
import no.nav.lydia.helper.hentAlleSamarbeid
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitetDto
import no.nav.lydia.kartlegging.Spørreundersøkelse
import no.nav.lydia.kartlegging.Spørreundersøkelse.Type.Behovsvurdering
import no.nav.lydia.kartlegging.Spørreundersøkelse.Type.Evaluering
import no.nav.lydia.kartlegging.SpørreundersøkelseDto
import no.nav.lydia.kartlegging.SpørsmålDto
import no.nav.lydia.kartlegging.TemaDto
import no.nav.lydia.samarbeidsperiode.IASakDto
import org.junit.experimental.categories.Category
import java.util.UUID
import kotlin.String
import kotlin.test.Test

class DbDumpTest {
    @Category(CommandLineOnlyTest::class) // OBS: ikke fjern denne ellers vil denne testen kjøre i CI (GitHub actions)
    @Test
    fun createTestDump() {
        VirksomhetHelper.lastInnStandardTestdata(200)

        opprettVirksomheterIForskjelligeStatuser()

        opprettSlettedeVirksomheter()

        opprettVirksomhetMedKartlegginger()

        opprettVirksomhetMedFlereSaker()

        opprettvirksomhetMedPublisertPlan()

        opprettVirksomhetMedSalesforceAktiviteter()

        val jdbcUrl = postgresContainerHelper.dataSource.jdbcUrl
        jdbcUrl shouldStartWith "jdbc:postgresql"
        val portOgDbNavn = getPortAndDBnameFromJdbcUrl(jdbcUrl)
        val port = portOgDbNavn.first
        val database = portOgDbNavn.second

        ProcessBuilder("./dump_local_container_db.sh", port, database, "localhost")
            .redirectOutput(ProcessBuilder.Redirect.INHERIT)
            .start()
            .waitFor()
    }

    private fun opprettSlettedeVirksomheter() {
        val slettetVirksomhetUtenAktivitet = lastInnNyVirksomhet(
            nyVirksomhet = TestVirksomhet.nyVirksomhet(navn = "SLETTET VIRKSOMHET AS"),
        )
        VirksomhetHelper.sendSlettingForVirksomhet(virksomhet = slettetVirksomhetUtenAktivitet)

        val slettetVirksomhetMedAktivitet = lastInnNyVirksomhet(
            nyVirksomhet = TestVirksomhet.nyVirksomhet(navn = "SLETTET VIRKSOMHET MED AKTIVITET AS"),
        )

        slettetVirksomhetMedAktivitet.opprettOgFullførSamarbeidsperiode()

        VirksomhetHelper.sendSlettingForVirksomhet(slettetVirksomhetMedAktivitet)

        val slettetVirksomhetMedAktivSak = lastInnNyVirksomhet(
            nyVirksomhet = TestVirksomhet.nyVirksomhet(navn = "SLETTET VIRKSOMHET MED AKTIV SAK AS"),
        )

        aktivSamarbeidsperiode(virksomhet = slettetVirksomhetMedAktivSak)
            .leggTilFolger(authContainerHelper.saksbehandler3.token)
            .oppdaterHendelsesTidspunkter(30)

        VirksomhetHelper.sendSlettingForVirksomhet(slettetVirksomhetMedAktivSak)
    }

    private fun opprettVirksomhetMedFlereSaker() {
        val virksomhet = lastInnNyVirksomhet(
            nyVirksomhet = TestVirksomhet.nyVirksomhet(navn = "HURRA MEG RUNDT AS"),
        )

        // eldgammel samarbeidsperiode
        aktivSamarbeidsperiode(virksomhet = virksomhet)
            .leggTilFolger(authContainerHelper.saksbehandler3.token)
            .fullførSamarbeidsperiode()
            .oppdaterHendelsesTidspunkter(180)

        // gammel samarbeidsperiode
        aktivSamarbeidsperiode(virksomhet = virksomhet)
            .leggTilFolger(authContainerHelper.saksbehandler3.token)
            .fullførSamarbeidsperiode()
            .oppdaterHendelsesTidspunkter(90)

        // aktiv samarbeidsperiode
        aktivSamarbeidsperiode(virksomhet = virksomhet)
            .leggTilFolger(authContainerHelper.saksbehandler3.token)
    }

    private fun opprettVirksomhetMedKartlegginger() {
        val sak = aktivSamarbeidsperiode(
            virksomhet = lastInnNyVirksomhet(nyVirksomhet = TestVirksomhet.nyVirksomhet(orgnr = "123459876", navn = "SPENSTIG KATTEDYR")),
            samarbeidsnavn = "Avdeling Pusekatt",
        )

        // -- behovsvurdering, kun opprettet
        sak.opprettBehovsvurdering()

        // -- startet behovsvurdering
        sak.opprettBehovsvurdering().start(
            orgnummer = sak.orgnr,
            saksnummer = sak.saksnummer,
        )

        // -- fullført behovsvurdering alle temaer besvart med for få svar
        sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 1, type = Behovsvurdering)

        // -- fullført behovsvurdering alle temaer besvart med 3 svar
        sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 3, type = Behovsvurdering)

        // -- fullført behovsvurdering alle temaer besvart med 10 svar
        sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 10, type = Behovsvurdering)

        // -- fullført behovsvurdering alle temaer besvart med 10 svar, PUBLISERT
        val publisertBehovsvurdering = sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 10, type = Behovsvurdering)
        val dok = DokumentPubliseringHelper.publiserDokument(
            dokumentReferanseId = publisertBehovsvurdering.id,
            dokumentType = DokumentPubliseringDto.Type.BEHOVSVURDERING,
            token = authContainerHelper.saksbehandler1.token,
        ).third.get()
        DokumentPubliseringHelper.sendKvittering(dokument = dok, sak.hentAlleSamarbeid().first().id)

        // -- fullført behovsvurdering alle temaer besvart med 10 svar, PUBLISERER
        val publisererBehovsvurdering = sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 10, type = Behovsvurdering)
        DokumentPubliseringHelper.publiserDokument(
            dokumentReferanseId = publisererBehovsvurdering.id,
            dokumentType = DokumentPubliseringDto.Type.BEHOVSVURDERING,
            token = authContainerHelper.saksbehandler1.token,
        )

        // -- fullført behovsvurdering kun ett tema full besvart
        sak.kartleggingFørsteTemaBesvart(antallSvarPåSpørsmål = 10, type = Behovsvurdering)

        // -- fullført behovsvurdering med andre tema halvt besvart
        sak.kartleggingMedHalvtBesvartTema(antallSvarPåSpørsmål = 10, type = Behovsvurdering)

        sak.opprettEnPlan(plan = hentPlanMal().inkluderAlt())

        sak.opprettEvaluering()

        sak.opprettEvaluering().start(
            orgnummer = sak.orgnr,
            saksnummer = sak.saksnummer,
        )

        sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 1, type = Evaluering)

        // -- fullført evaluering alle temaer besvart med 3 svar
        sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 3, type = Evaluering)

        // -- fullført evaluering alle temaer besvart med 10 svar
        sak.kartleggingAlleSpørsmålBesvart(antallSvarPåSpørsmål = 10, type = Evaluering)

        // -- fullført evaluering kun ett tema full besvart
        sak.kartleggingFørsteTemaBesvart(antallSvarPåSpørsmål = 10, type = Evaluering)

        // -- fullført evaluering med andre tema halvt besvart
        sak.kartleggingMedHalvtBesvartTema(antallSvarPåSpørsmål = 10, type = Evaluering)

        sak.leggTilFolger(authContainerHelper.saksbehandler3.token)
    }

    private fun IASakDto.kartleggingMedHalvtBesvartTema(
        antallSvarPåSpørsmål: Int = 3,
        type: Spørreundersøkelse.Type,
    ) {
        val sesjonsIder = (1..antallSvarPåSpørsmål).map { UUID.randomUUID().toString() }
        val behovsvurdering = this.opprettKartlegging(type = type)
        behovsvurdering.start(orgnummer = orgnr, saksnummer = this.saksnummer)
        besvarSpørsmålITemaer(listOf(behovsvurdering.temaer.first()), sesjonsIder, behovsvurdering.id)
        besvarSpørsmålITemaer(listOf(behovsvurdering.temaer[1]), sesjonsIder, behovsvurdering.id) {
            it.chunked(it.size / 2).first()
        }
        behovsvurdering.fullfør(orgnummer = orgnr, saksnummer = this.saksnummer)
    }

    private fun IASakDto.kartleggingFørsteTemaBesvart(
        antallSvarPåSpørsmål: Int = 3,
        type: Spørreundersøkelse.Type,
    ) {
        behovsVurderingMedTemaerBesvart(antallSvarPåSpørsmål, type) { it.temaer.take(1) }
    }

    private fun IASakDto.kartleggingAlleSpørsmålBesvart(
        antallSvarPåSpørsmål: Int = 3,
        type: Spørreundersøkelse.Type,
    ): SpørreundersøkelseDto = behovsVurderingMedTemaerBesvart(antallSvarPåSpørsmål, type) { it.temaer }

    private fun IASakDto.behovsVurderingMedTemaerBesvart(
        antallSvarPåSpørsmål: Int,
        type: Spørreundersøkelse.Type,
        block: (SpørreundersøkelseDto) -> List<TemaDto>,
    ): SpørreundersøkelseDto {
        val sesjonsIder = (1..antallSvarPåSpørsmål).map { UUID.randomUUID().toString() }
        val behovsvurdering = this.opprettKartlegging(type = type)
        behovsvurdering.start(orgnummer = orgnr, saksnummer = this.saksnummer)
        besvarSpørsmålITemaer(block(behovsvurdering), sesjonsIder, behovsvurdering.id)
        return behovsvurdering.fullfør(orgnummer = orgnr, saksnummer = this.saksnummer)
    }

    private fun besvarSpørsmålITemaer(
        temaer: List<TemaDto>,
        sesjonsIder: List<String>,
        spørreundersøkelseId: String,
        filter: (List<SpørsmålDto>) -> List<SpørsmålDto> = { it },
    ) {
        temaer.forEach { temaDto ->
            filter(temaDto.spørsmålOgSvaralternativer).forEach { spørsmålDto ->
                sesjonsIder.forEach { sesjonId ->
                    IASakSpørreundersøkelseHelper.sendKartleggingSvarTilKafka(
                        kartleggingId = spørreundersøkelseId,
                        spørsmålId = spørsmålDto.id,
                        sesjonId = sesjonId,
                        svarIder = listOf(spørsmålDto.svaralternativer.random().svarId),
                    )
                }
            }
        }
    }

    private fun opprettVirksomheterIForskjelligeStatuser() {
        listOf(
            authContainerHelper.saksbehandler1.token,
            authContainerHelper.saksbehandler2.token,
        ).forEach { token ->
            // -- Prioritert virksomhet
            vurderVirksomhet()

            // -- Prioritert virksomhet eierskap tatt
            vurderVirksomhet().bliEier(token = token)

            // -- Virksomhet biståes med ett samarbeid
            vurderVirksomhet()
                .leggTilFolger(token = token)
                .opprettSamarbeid(token = token)
        }
    }

    private fun opprettvirksomhetMedPublisertPlan() {
        val token = authContainerHelper.saksbehandler1.token
        val virksomhet = lastInnNyVirksomhet(
            nyVirksomhet = TestVirksomhet.nyVirksomhet(navn = "VIRKSOMHET MED PUBLISERT SAMARBEIDSPLAN"),
        )
        val samarbeidsperiode = vurderVirksomhet(virksomhet)
            .leggTilFolger(token = token)
        val samarbeid = samarbeidsperiode
            .opprettSamarbeid(token = token)
        val plan = samarbeid
            .opprettSamarbeidsplan(orgnr = virksomhet.orgnr, token = token)
        val response = DokumentPubliseringHelper.publiserDokument(
            plan.id,
            dokumentType = DokumentPubliseringDto.Type.SAMARBEIDSPLAN,
            token = token,
        )

        sendKvittering(
            dokument = response.third.get(),
            samarbeidId = samarbeidsperiode.hentAlleSamarbeid().first().id,
        )
        samarbeidsperiode.hentPlan(token = token).publiseringStatus shouldBe DokumentPubliseringDto.Status.PUBLISERT
    }

    private fun opprettVirksomhetMedSalesforceAktiviteter() {
        val token = authContainerHelper.saksbehandler1.token
        val virksomhet = lastInnNyVirksomhet(nyVirksomhet = TestVirksomhet.nyVirksomhet(navn = "VIRKSOMHET MED SALESFORCE-AKTIVITETER"))
        val samarbeidsperiode = vurderVirksomhet(virksomhet).leggTilFolger(token = token)
        val samarbeid = samarbeidsperiode.opprettSamarbeid(token = token)
        val plan = samarbeid.opprettSamarbeidsplan(orgnr = virksomhet.orgnr, token = token)
        val salesforceAktiviteter = listOf(
            SalesforceAktivitetDto(
                Id__c = UUID.randomUUID().toString(),
                LastModifiedDate__c = "2026-05-18T12:53:38.627591+01:00[Europe/Oslo]",
                EventType__c = "Created",
                TaskEvent__c = "Oppgave",
                IACaseNumber__c = samarbeidsperiode.saksnummer,
                IACooperationId__c = samarbeid.id.toString(),
                IAPlanId__c = plan.id,
                Service__c = "Partssamarbeid",
                IASubtheme__c = "Utvikle partssamarbeidet",
                ActivityDate__c = "2026-05-18T02:00+01:00[Europe/Oslo]",
                CompletedDate__c = "2026-05-18T12:53:34.160+01:00[Europe/Oslo]",
                StartDateTime__c = null,
                EndDateTime__c = null,
                Status__c = "Fullført",
                Subject__c = "Tydeligere rolleavklaring",
            ),
            SalesforceAktivitetDto(
                Id__c = UUID.randomUUID().toString(),
                LastModifiedDate__c = "2026-05-18T12:54:31.816787+01:00[Europe/Oslo]",
                EventType__c = "Created",
                TaskEvent__c = "Oppgave",
                IACaseNumber__c = samarbeidsperiode.saksnummer,
                IACooperationId__c = samarbeid.id.toString(),
                IAPlanId__c = plan.id,
                Service__c = "Arbeidsmiljø",
                IASubtheme__c = "Utvikle arbeidsmiljøet;Endring og omstilling;Oppfølging av arbeidsmiljøundersøkelser;Livsfaseorientert personalpolitikk",
                ActivityDate__c = "2026-05-18T02:00+01:00[Europe/Oslo]",
                Status__c = "Åpen",
                Subject__c = "Virksomheten plikter å ta konkrete grep for arbeidsmiljøet",
            ),
            SalesforceAktivitetDto(
                Id__c = UUID.randomUUID().toString(),
                LastModifiedDate__c = "2026-05-18T13:12:05.058019+01:00[Europe/Oslo]",
                EventType__c = "Created",
                TaskEvent__c = "Møte",
                IACaseNumber__c = samarbeidsperiode.saksnummer,
                IACooperationId__c = samarbeid.id.toString(),
                IAPlanId__c = plan.id,
                Service__c = "Partssamarbeid",
                IASubtheme__c = "Utvikle partssamarbeidet",
                ActivityDate__c = "2026-05-19T02:00+01:00[Europe/Oslo]",
                StartDateTime__c = "2026-05-19T14:00+01:00[Europe/Oslo]",
                EndDateTime__c = "2026-05-19T15:00+01:00[Europe/Oslo]",
                Subject__c = "Avtale plan fremover",
                OwnerNavIdent__c = "S12345",
            ),
            SalesforceAktivitetDto(
                Id__c = UUID.randomUUID().toString(),
                LastModifiedDate__c = "2026-12-02T13:12:05.058019+01:00[Europe/Oslo]",
                EventType__c = "Created",
                TaskEvent__c = "Møte",
                IACaseNumber__c = samarbeidsperiode.saksnummer,
                IACooperationId__c = samarbeid.id.toString(),
                IAPlanId__c = plan.id,
                Service__c = "Partssamarbeid",
                IASubtheme__c = "Utvikle partssamarbeidet",
                ActivityDate__c = "2026-05-19T02:00+01:00[Europe/Oslo]",
                StartDateTime__c = "2026-12-24T17:00+01:00[Europe/Oslo]",
                EndDateTime__c = "2026-12-24T23:00+01:00[Europe/Oslo]",
                Subject__c = "Prate med julenissen",
                OwnerNavIdent__c = "M12345",
            ),
            SalesforceAktivitetDto(
                Id__c = UUID.randomUUID().toString(),
                LastModifiedDate__c = "2026-12-02T13:12:05.058019+01:00[Europe/Oslo]",
                EventType__c = "Created",
                TaskEvent__c = "Møte",
                IACaseNumber__c = samarbeidsperiode.saksnummer,
                IACooperationId__c = samarbeid.id.toString(),
                IAPlanId__c = plan.id,
                Service__c = "Partssamarbeid",
                IASubtheme__c = "Utvikle partssamarbeidet",
                ActivityDate__c = "2026-05-19T12:00+01:00[Europe/Oslo]",
                StartDateTime__c = "2099-09-19T11:11+01:00[Europe/Oslo]",
                EndDateTime__c = "2099-09-19T22:22+01:00[Europe/Oslo]",
                Subject__c = "Droider snakker",
                OwnerNavIdent__c = "A12345",
            ),
        )
        salesforceAktiviteter.forEach { salesforceAktivitet ->
            kafkaContainerHelper.sendOgVentTilKonsumert(
                nøkkel = salesforceAktivitet.Id__c,
                melding = Json.encodeToString(salesforceAktivitet),
                topic = Topic.SALESFORCE_AKTIVITET_TOPIC,
            )
        }
    }

    @Test
    fun `finner port og db navn fra en Jdbc url`() {
        val jdbcUrl = "jdbc:postgresql://localhost:49255/lydia-api-container-db?loggerLevel=OFF"
        val results = getPortAndDBnameFromJdbcUrl(jdbcUrl)

        results.first shouldBe "49255"
        results.second shouldBe "lydia-api-container-db"
    }

    companion object {
        fun getPortAndDBnameFromJdbcUrl(jdbcUrl: String): Pair<String?, String?> {
            val regex = """jdbc:postgresql://localhost:(?<port>\d+)/(?<db>([a-z-]+)+)\?*""".toRegex()
            val matchResult = regex.find(jdbcUrl)!!

            val port = matchResult.groups["port"]?.value
            val db = matchResult.groups["db"]?.value

            return Pair(port, db)
        }
    }
}
