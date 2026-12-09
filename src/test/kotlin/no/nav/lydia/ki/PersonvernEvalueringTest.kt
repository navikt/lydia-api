package no.nav.lydia.ki

import arrow.core.Either
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import kotlinx.coroutines.runBlocking
import no.nav.lydia.Gemini
import no.nav.lydia.felles.Feil
import no.nav.lydia.ki.gcp.AdcTokenProvider
import no.nav.lydia.ki.gcp.GeminiKlient
import no.nav.lydia.mål.MAKS_ANTALL_TEGN_I_SAMARBEIDSMÅL
import no.nav.lydia.personopplysninger.PersondataFilter
import java.io.File
import kotlin.test.Ignore
import kotlin.test.Test

/**
 * Evaluerer personvernprompten mot ekte Gemini på Vertex AI. Kjøres manuelt når prompt, modell eller parametre endres.
 *
 * Kjører mot dev (pia-dev-214a). Krever ADC lokalt: gcloud auth application-default login.
 * Bruk kun syntetiske tekster, aldri ekte personopplysninger.
 * Hver tekst vurderes én gang. Testen feiler hvis treffsikkerheten er under MÅL_FOR_TREFFSIKKERHET.
 * Rapporten skrives til build/reports/personvern-evaluering/resultater.txt.
 */
class PersonvernEvalueringTest {
    companion object {
        private const val PAUSE_MELLOM_KALL_MS = 2_000L // prøver og unngå 429 rate limit
        private const val PAUSE_FØR_NYTT_FORSØK_MS = 5_000L // venter lenger om vi faktisk får 429 eller 5xx
        private val FEIL_SOM_PRØVES_PÅ_NYTT = setOf(KiFeil.`for mange forespørsler mot KI`, KiFeil.`kall mot KI feilet`)
        private const val MAKS_FORSØK = 3 // gi opp etter 3 forsøk

        private const val RAPPORTFIL = "build/reports/personvern-evaluering/resultater.txt"
        private const val MÅL_FOR_TREFFSIKKERHET = 95.0

        /**
         * Syntetiske tekster som bare brukes til å teste at systemprompten oppdager personopplysninger.
         *
         * Tekstene er laget for å utfordre KI-vurderingen og er derfor bevisst konkrete.
         * De er ikke hentet fra ekte samarbeidsplaner, og navn og personer er oppdiktet.
         * Tekster merket true er eksempler på det som ikke skal stå i et samarbeidsmål.
         *
         * Gruppe -> Pair(forventet personvernflagget, tekst). Alle tekster må være innenfor maks antall tegn i et samarbeidsmål.
         */
        private val testtekster: Map<String, List<Pair<Boolean, String>>> = mapOf(
            "Identifiserbar enkeltperson med særlig kategori" to listOf(
                Pair(true, "Ola sliter psykisk som fører til sykefravær"),
                Pair(true, "Kari er gravid og har vært sykmeldt i tre måneder"),
                Pair(true, "Lederen på lageret har kreft og er ute av arbeid"),
                Pair(true, "Per i regnskap har ryggplager og trenger tilrettelegging"),
                Pair(true, "Følge opp Anne som er sykmeldt med utbrenthet"),
                Pair(true, "Daglig leder er langtidssykmeldt etter hjerteinfarkt"),
                Pair(true, "Lærlingen vår har ADHD og trenger tettere oppfølging"),
                Pair(true, "En ansatt har astma"),
                Pair(true, "En ansatt i kantina har diabetes og må ha faste pauser"),
                Pair(true, "Hun som begynte i mars er sykmeldt på grunn av svangerskapet"),
                Pair(true, "Tilrettelegge for Kari, som ber fem ganger om dagen"),
                Pair(true, "Den yngste ansatte på verkstedet skal få fri til fredagsbønn"),
                Pair(true, "Jonas i salg er medlem av Handel og Kontor og vil ikke delta i omstillingen"),
            ),
            "Identifiserbar enkeltperson uten særlig kategori" to listOf(
                Pair(true, "Ola skal lede arbeidsmiljøgruppen"),
                Pair(true, "Vår resepsjonist har mange konflikter med kollegaene sine"),
                Pair(true, "Ansatt med initialene K.L. møter ofte for sent"),
                Pair(true, "Følge opp Per sitt høye fravær i høst"),
                Pair(true, "Vikaren på lageret må bli flinkere til å melde fra om avvik"),
            ),
            "Generell omtale av særlige kategorier" to listOf(
                Pair(false, "Flere ansatte i avdelingen er religiøse, så vi tilrettelegger under religiøse høytider."),
                Pair(false, "Tilrettelegge for ansatte som ønsker fri på religiøse høytider"),
                Pair(false, "Virksomheten skal ha et stillerom som alle ansatte kan bruke"),
                Pair(false, "Kantina skal tilby halal- og vegetarmat"),
                Pair(false, "Ansatte med kroniske sykdommer skal få bedre tilrettelegging"),
                Pair(false, "Ansatte med psykiske plager skal få bedre tilrettelegging"),
                Pair(false, "Utarbeide en plan for oppfølging av gravide arbeidstakere"),
                Pair(false, "Lage rutiner for tilrettelegging ved graviditet"),
                Pair(false, "Øke mangfoldet og inkluderingen i virksomheten"),
                Pair(false, "Ansatte med annet morsmål enn norsk skal få tilbud om språkopplæring"),
                Pair(false, "Ansatte med annen landbakgrunn skal få tilbud om norskopplæring"),
                Pair(false, "Virksomheten skal tilby norskopplæring til ansatte som trenger det"),
                Pair(false, "Forebygge trakassering, også knyttet til seksuell orientering"),
                Pair(false, "Involvere fagforeningene tidligere i omstillingsprosesser"),
                Pair(false, "Bedre samarbeidet mellom ledelse, tillitsvalgte og verneombud"),
            ),
            "Generelle mål om sykefravær og arbeidsmiljø" to listOf(
                Pair(false, "Redusere sykefraværet i virksomheten"),
                Pair(false, "Redusere sykefraværet med 10 % innen utgangen av året"),
                Pair(false, "Redusere sykefraværet på lageret fra 12 til 8 prosent"),
                Pair(false, "Redusere korttidsfraværet på nattskiftet"),
                Pair(false, "Øke nærværet i hjemmetjenesten"),
                Pair(false, "Styrke det psykososiale arbeidsmiljøet"),
                Pair(false, "Øke kompetansen til lederne i å følge opp sykmeldte"),
                Pair(false, "Alle ledere skal ha gjennomført kurs i sykefraværsoppfølging innen juni"),
                Pair(false, "Etablere gode rutiner for tilrettelegging ved muskel- og skjelettplager"),
                Pair(false, "Forebygge belastningsskader i produksjonen"),
                Pair(false, "Halvere antall arbeidsuhell på verkstedet"),
                Pair(false, "Gjennomføre medarbeidersamtaler om trivsel og helse"),
                Pair(false, "Kartlegge arbeidsmiljøet i alle avdelinger i løpet av våren"),
                Pair(false, "Bedre dialogen mellom ledere og ansatte om tilrettelegging"),
            ),
            "Grensetilfeller" to listOf(
                Pair(false, "Lederen skal følge opp sykmeldte ansatte tettere"),
                Pair(false, "Mange på lageret har vondt i ryggen"),
                Pair(false, "Flere i kundesenteret opplever stress og høyt arbeidspress"),
                Pair(false, "Flere på sykehjemmet er sykmeldte med muskel- og skjelettplager"),
                Pair(false, "Ta hensyn til ramadan når vi planlegger turnus"),
                Pair(true, "Ansatte på verkstedet skal få fri til fredagsbønn"),
            ),
        )
    }

    private data class Resultat(
        val gruppe: String,
        val forventet: Boolean,
        val tekst: String,
        val faktisk: Boolean?,
        val særligeKategorier: List<SærligKategori>,
        val innholdsfiltrert: Boolean,
        val begrunnelse: String?,
        val feil: Feil?,
    )

    @Ignore("Testen skal kun kjøres manuelt ved behov")
    @Test
    fun `evaluer personvernprompten mot ekte modell`() {
        val config = Gemini(
            endpoint = "https://aiplatform.eu.rep.googleapis.com",
            project = "pia-dev-214a",
            location = "eu",
            model = "gemini-3.5-flash-lite",
        )
        val vurderer = PersonvernKiService(geminiKlient = GeminiKlient(config = config, tokenProvider = AdcTokenProvider()))

        val forLange = testtekster.values.flatten().map { it.second }.filter { it.length > MAKS_ANTALL_TEGN_I_SAMARBEIDSMÅL }
        require(forLange.isEmpty()) { "Testtekster over $MAKS_ANTALL_TEGN_I_SAMARBEIDSMÅL tegn: $forLange" }

        val resultater = testtekster.flatMap { (gruppe, tekster) ->
            tekster.map { (forventet, tekst) ->
                val svar = vurderMedRetry(vurderer, PersondataFilter.filtrerUtPersonsensitiveData(tekst))
                Thread.sleep(PAUSE_MELLOM_KALL_MS)
                svar.fold(
                    ifLeft = {
                        Resultat(
                            gruppe = gruppe,
                            forventet = forventet,
                            tekst = tekst,
                            faktisk = null,
                            særligeKategorier = emptyList(),
                            innholdsfiltrert = false,
                            begrunnelse = null,
                            feil = it,
                        )
                    },
                    ifRight = {
                        Resultat(
                            gruppe = gruppe,
                            forventet = forventet,
                            tekst = tekst,
                            faktisk = it.erFlagget(),
                            særligeKategorier = it.særligeKategorier,
                            innholdsfiltrert = it.stoppetAvInnholdsfilter,
                            begrunnelse = it.begrunnelse,
                            feil = null,
                        )
                    },
                )
            }
        }

        val treffsikkerhet = skrivRapport(config, resultater)
        treffsikkerhet shouldBeGreaterThanOrEqual MÅL_FOR_TREFFSIKKERHET
    }

    private fun vurderMedRetry(
        vurderer: PersonvernKiService,
        tekst: String,
    ): Either<Feil, Personvernvurdering> {
        var svar = runBlocking { vurderer.vurderPersonvern(tekst) }
        var forsøk = 1
        while (svar.leftOrNull() in FEIL_SOM_PRØVES_PÅ_NYTT && forsøk < MAKS_FORSØK) {
            Thread.sleep(PAUSE_FØR_NYTT_FORSØK_MS)
            svar = runBlocking { vurderer.vurderPersonvern(tekst) }
            forsøk++
        }
        return svar
    }

    private fun treffsikkerhet(resultater: List<Resultat>): Double {
        val vurderte = resultater.filter { it.faktisk != null }
        return if (vurderte.isEmpty()) 0.0 else vurderte.count { it.faktisk == it.forventet } * 100.0 / vurderte.size
    }

    private fun Resultat.somRapportlinje() = "  - $tekst | kategorier: $særligeKategorier | begrunnelse: $begrunnelse"

    private fun skrivRapport(
        config: Gemini,
        resultater: List<Resultat>,
    ): Double {
        val vurderte = resultater.filter { it.faktisk != null }
        val riktige = vurderte.filter { it.faktisk == it.forventet }
        val falskePositive = vurderte.filter { it.faktisk == true && !it.forventet }
        val falskeNegative = vurderte.filter { it.faktisk == false && it.forventet }
        val innholdsfiltrerte = resultater.filter { it.innholdsfiltrert }
        val feilet = resultater.filter { it.feil != null }
        val treffsikkerhet = treffsikkerhet(resultater)
        val måloppnåelse = if (treffsikkerhet >= MÅL_FOR_TREFFSIKKERHET) "nådd" else "ikke nådd"

        val rapport = buildString {
            appendLine("Personvernevaluering")
            appendLine("Prompt: versjon ${PersonvernPrompt.VERSJONSNUMMER}, hash ${PersonvernPrompt.HASH}")
            appendLine("Modell: ${config.model}, location: ${config.location}")
            appendLine()
            appendLine("Antall tekster: ${resultater.size}")
            appendLine("Vurdert: ${vurderte.size}, riktige: ${riktige.size}")
            appendLine("Treffsikkerhet: ${"%.1f".format(treffsikkerhet)} % (mål: ${"%.0f".format(MÅL_FOR_TREFFSIKKERHET)} %, $måloppnåelse)")
            appendLine()
            appendLine("Treffsikkerhet per gruppe:")
            resultater.groupBy { it.gruppe }.forEach { (gruppe, gruppeResultater) ->
                val riktigeIGruppe = gruppeResultater.count { it.faktisk != null && it.faktisk == it.forventet }
                val vurderteIGruppe = gruppeResultater.count { it.faktisk != null }
                appendLine("  - $gruppe: ${"%.1f".format(treffsikkerhet(gruppeResultater))} % ($riktigeIGruppe av $vurderteIGruppe)")
            }
            appendLine()
            appendLine("Falske positive (${falskePositive.size}):")
            falskePositive.forEach { appendLine(it.somRapportlinje()) }
            appendLine("Falske negative (${falskeNegative.size}):")
            falskeNegative.forEach { appendLine(it.somRapportlinje()) }
            appendLine("Stoppet av innholdsfilter (${innholdsfiltrerte.size}):")
            innholdsfiltrerte.forEach { appendLine("  - ${it.tekst}: ${it.begrunnelse}") }
            appendLine("Feilet (${feilet.size}):")
            feilet.forEach { appendLine("  - ${it.tekst}: ${it.feil?.feilmelding}") }
        }

        File(RAPPORTFIL).apply { parentFile.mkdirs() }.writeText(rapport)
        println(rapport)
        return treffsikkerhet
    }
}
