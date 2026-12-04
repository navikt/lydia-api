package no.nav.lydia.samarbeid

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toKotlinLocalDateTime
import kotlinx.serialization.Serializable
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitet
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitet.Companion.AktivitetsType
import java.time.ZonedDateTime

@Serializable
data class SalesforceMøteAktivitet(
    val id: String,
    val sistEndretISalesforce: LocalDateTime,
    val saksnummer: String,
    val samarbeidsId: Int?,
    val møteStart: LocalDateTime,
    val møteSlutt: LocalDateTime,
    val emne: String?,
)

private fun ZonedDateTime.toKotlinLocalDateTime() = toLocalDateTime().toKotlinLocalDateTime()

internal fun SalesforceAktivitet.tilMøte() =
    takeIf { this.type == AktivitetsType.Møte }?.run {
        SalesforceMøteAktivitet(
            id = id,
            sistEndretISalesforce = sistEndretISalesforce.toKotlinLocalDateTime(),
            saksnummer = saksnummer,
            samarbeidsId = samarbeidsId,
            møteStart = møteStart!!.toKotlinLocalDateTime(),
            møteSlutt = møteSlutt!!.toKotlinLocalDateTime(),
            emne = emne,
        )
    }
