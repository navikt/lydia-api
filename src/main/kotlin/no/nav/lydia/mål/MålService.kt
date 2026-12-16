package no.nav.lydia.mål

import arrow.core.Either
import arrow.core.flatMap
import arrow.core.left
import arrow.core.right
import kotliquery.TransactionalSession
import no.nav.lydia.felles.Feil
import no.nav.lydia.tilstandsmaskin.Transaction
import org.slf4j.LoggerFactory
import javax.sql.DataSource

class MålService(
    private val dataSource: DataSource,
) {
    private val log = LoggerFactory.getLogger(this::class.java)

    fun hentSykefraværsmål(samarbeidId: Int): Either<Feil, List<SykefraværsmålDto>> =
        Either.catch {
            Transaction(dataSource).transactional { MålTransactional.hentSykefraværsmål(samarbeidId) }
        }.mapLeft {
            log.error("Feil ved henting av sykefraværsmål for samarbeid $samarbeidId", it)
            MålFeil.`feil ved henting av sykefraværsmål`
        }

    fun hentSamarbeidsmål(samarbeidId: Int): Either<Feil, List<SamarbeidsmålDto>> =
        Either.catch {
            Transaction(dataSource).transactional { MålTransactional.hentSamarbeidsmål(samarbeidId) }
        }.mapLeft {
            log.error("Feil ved henting av samarbeidsmål for samarbeid $samarbeidId", it)
            MålFeil.`feil ved henting av samarbeidsmål`
        }

    fun lagreSykefraværsmål(
        samarbeidId: Int,
        sykefraværsmål: List<SykefraværsmålDto>,
        endretAv: String,
    ): Either<Feil, List<SykefraværsmålDto>> =
        Either.catch {
            Transaction(dataSource).transactional {
                validerSykefraværsmålMotLagrede(samarbeidId, sykefraværsmål)?.left() ?: run {
                    MålTransactional.lagreSykefraværsmål(samarbeidId, sykefraværsmål, endretAv)
                    MålTransactional.hentSykefraværsmål(samarbeidId).right()
                }
            }
        }.mapLeft {
            log.error("Feil ved lagring av sykefraværsmål for samarbeid $samarbeidId", it)
            MålFeil.`feil ved lagring av mål`
        }.flatMap { it }

    fun lagreSamarbeidsmål(
        samarbeidId: Int,
        samarbeidsmål: List<SamarbeidsmålDto>,
        endretAv: String,
    ): Either<Feil, List<SamarbeidsmålDto>> =
        Either.catch {
            Transaction(dataSource).transactional {
                validerSamarbeidsmålMotLagrede(samarbeidId, samarbeidsmål)?.left() ?: run {
                    MålTransactional.lagreSamarbeidsmål(samarbeidId, samarbeidsmål, endretAv)
                    MålTransactional.hentSamarbeidsmål(samarbeidId).right()
                }
            }
        }.mapLeft {
            log.error("Feil ved lagring av samarbeidsmål for samarbeid $samarbeidId", it)
            MålFeil.`feil ved lagring av mål`
        }.flatMap { it }

    context(tx: TransactionalSession)
    private fun validerSykefraværsmålMotLagrede(
        samarbeidId: Int,
        sykefraværsmål: List<SykefraværsmålDto>,
    ): Feil? {
        val lagredeTyper = MålTransactional.hentSykefraværsmål(samarbeidId).associate { it.id to it.type }
        val sykefraværsmålMedId = sykefraværsmål.filter { it.id != null }
        return when {
            sykefraværsmålMedId.any { it.id !in lagredeTyper } -> MålFeil.`ugyldig id på sykefraværsmål`
            sykefraværsmålMedId.any { lagredeTyper[it.id] != it.type } -> MålFeil.`endret type på sykefraværsmål`
            else -> null
        }
    }

    context(tx: TransactionalSession)
    private fun validerSamarbeidsmålMotLagrede(
        samarbeidId: Int,
        samarbeidsmål: List<SamarbeidsmålDto>,
    ): Feil? {
        val lagredeIder = MålTransactional.hentSamarbeidsmål(samarbeidId).mapNotNull { it.id }.toSet()
        return if (samarbeidsmål.any { it.id != null && it.id !in lagredeIder }) {
            MålFeil.`ugyldig id på samarbeidsmål`
        } else {
            null
        }
    }
}
