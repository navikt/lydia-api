package no.nav.lydia.samarbeid

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toKotlinLocalDateTime
import kotlinx.serialization.Serializable
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitet
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitet.Companion.AktivitetsType
import java.time.ZonedDateTime

@Serializable
data class Rådgiver(
    val navIdent: String,
    val navn: String?,
)

@Serializable
data class SalesforceMøteAktivitet(
    val id: String,
    val saksnummer: String,
    val samarbeidsId: Int?,
    val møteStart: LocalDateTime,
    val møteSlutt: LocalDateTime,
    val emne: String?,
    val møteStatus: MøteStatus,
    val rådgiver: Rådgiver?,
)

enum class MøteStatus {
    PLANLAGT,
    GJENNOMFØRT,
    ;

    companion object {
        fun fraMøtetid(møteSlutt: ZonedDateTime): MøteStatus {
            val now = ZonedDateTime.now(møteSlutt.zone)
            return if (now <= møteSlutt) {
                PLANLAGT
            } else {
                GJENNOMFØRT
            }
        }
    }
}

private fun ZonedDateTime.toKotlinLocalDateTime() = toLocalDateTime().toKotlinLocalDateTime()

internal fun SalesforceAktivitet.tilMøte(hentNavnFraNavIdent: (String) -> String?) =
    takeIf { this.type == AktivitetsType.Møte }?.run {
        SalesforceMøteAktivitet(
            id = id,
            saksnummer = saksnummer,
            samarbeidsId = samarbeidsId,
            møteStart = møteStart!!.toKotlinLocalDateTime(),
            møteSlutt = møteSlutt!!.toKotlinLocalDateTime(),
            emne = emne,
            møteStatus = MøteStatus.fraMøtetid(møteSlutt = møteSlutt),
            rådgiver = eier?.let { navIdent ->
                Rådgiver(
                    navIdent = navIdent,
                    navn = hentNavnFraNavIdent(navIdent),
                )
            },
        )
    }
