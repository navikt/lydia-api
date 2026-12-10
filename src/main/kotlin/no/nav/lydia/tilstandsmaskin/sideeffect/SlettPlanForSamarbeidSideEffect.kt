package no.nav.lydia.tilstandsmaskin.sideeffect

import arrow.core.Either
import com.github.guepardoapps.kulid.ULID
import no.nav.lydia.appstatus.PlanHendelseType
import no.nav.lydia.felles.Feil
import no.nav.lydia.integrasjoner.azure.NavEnhet
import no.nav.lydia.samarbeidsperiode.IASak.Status.AKTIV
import no.nav.lydia.samarbeidsperiode.IASakshendelse
import no.nav.lydia.samarbeidsperiode.IASakshendelseType
import no.nav.lydia.samarbeidsplan.Plan
import no.nav.lydia.tilgangskontroll.fia.NavAnsatt.NavAnsattMedSaksbehandlerRolle
import no.nav.lydia.tilstandsmaskin.NyFlytService
import no.nav.lydia.tilstandsmaskin.Transaction
import no.nav.lydia.tilstandsmaskin.VirksomhetIATilstand
import no.nav.lydia.tilstandsmaskin.sideeffect.transactional.SamarbeidsperiodeTransactional.Companion.lagreHendelse
import no.nav.lydia.tilstandsmaskin.sideeffect.transactional.SamarbeidsperiodeTransactional.Companion.lagreHendelseTilSamarbeid
import no.nav.lydia.tilstandsmaskin.sideeffect.transactional.SamarbeidsperiodeTransactional.Companion.oppdaterStatusPåSak
import no.nav.lydia.tilstandsmaskin.sideeffect.transactional.SamarbeidsplanTransactional.Companion.lagreHendelseTilSamarbeidsplan
import no.nav.lydia.tilstandsmaskin.sideeffect.transactional.SamarbeidsplanTransactional.Companion.settPlanTilSlettet
import no.nav.lydia.tilstandsmaskin.sideeffect.transactional.TilstandVirksomhetTransactional.Companion.lagreEllerOppdaterVirksomhetTilstand
import java.time.LocalDateTime
import java.util.UUID

class SlettPlanForSamarbeidSideEffect(
    val orgnummer: String,
    val saksnummer: String,
    val samarbeidId: Int,
    val planId: UUID,
    val saksbehandler: NavAnsattMedSaksbehandlerRolle,
    val navEnhet: NavEnhet,
) : SideEffect<Plan>() {
    context(nyFlytService: NyFlytService)
    override fun apply(): Either<Feil, Plan> =
        nyFlytService.validerSlettingAvSamarbeidsplan(
            samarbeidId = samarbeidId,
            planId = planId,
        ).map { plan ->
            Transaction(nyFlytService.dataSource).transactional {
                val slettetPlan = settPlanTilSlettet(planId = plan.id)

                val slettPlanHendelse = lagreHendelse(
                    hendelse = IASakshendelse(
                        id = ULID.random(),
                        opprettetTidspunkt = LocalDateTime.now(),
                        saksnummer = saksnummer,
                        hendelsesType = IASakshendelseType.SLETT_SAMARBEIDSPLAN,
                        orgnummer = orgnummer,
                        opprettetAv = saksbehandler.navIdent,
                        opprettetAvRolle = saksbehandler.rolle,
                        navEnhet = navEnhet,
                        resulterendeStatus = null,
                    ),
                    sistEndretAvHendelseId = null,
                    resulterendeStatus = AKTIV,
                )

                lagreHendelseTilSamarbeid(
                    samarbeidId = samarbeidId,
                    hendelseId = slettPlanHendelse.id,
                )

                lagreHendelseTilSamarbeidsplan(
                    samarbeidsplanId = plan.id,
                    hendelseId = slettPlanHendelse.id,
                )

                val iaSakDto = oppdaterStatusPåSak(
                    saksnummer = saksnummer,
                    status = AKTIV,
                    endretAvHendelseId = slettPlanHendelse.id,
                    endretAv = saksbehandler.navIdent,
                )

                lagreEllerOppdaterVirksomhetTilstand(
                    orgnr = orgnummer,
                    tilstand = VirksomhetIATilstand.VirksomhetHarAktiveSamarbeid,
                )

                Pair(slettetPlan, iaSakDto)
            }.also { (slettetPlan, iaSakDto) ->
                nyFlytService.varsleIASakObservers(iaSakDto)
                nyFlytService.planService.varslePlanObservers(slettetPlan, PlanHendelseType.ENDRE_STATUS)
            }.first
        }
}
