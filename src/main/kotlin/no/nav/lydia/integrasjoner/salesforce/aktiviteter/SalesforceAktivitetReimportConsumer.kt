package no.nav.lydia.integrasjoner.salesforce.aktiviteter

import arrow.atomic.Atomic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import no.nav.lydia.Kafka
import no.nav.lydia.Topic
import no.nav.lydia.appstatus.Helse
import no.nav.lydia.appstatus.Helsesjekk
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.common.errors.RetriableException
import org.apache.kafka.common.errors.WakeupException
import org.apache.kafka.common.serialization.StringDeserializer
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.properties.Delegates
import kotlin.time.Duration.Companion.milliseconds

class SalesforceAktivitetReimportConsumer :
    CoroutineScope,
    Helsesjekk {
    private lateinit var job: Job
    private lateinit var kafka: Kafka
    private lateinit var kafkaConsumer: KafkaConsumer<String, String>
    private lateinit var salesforceAktivitetService: SalesforceAktivitetService
    private val topic = Topic.SALESFORCE_AKTIVITET_REIMPORT_TOPIC
    private val json = Json {
        ignoreUnknownKeys = true
    }
    private var dryRun by Delegates.notNull<Boolean>()

    private var antallAktiviteterLestTotalt = AtomicInteger()
    private var antallAktiviteterLestVellykket = AtomicInteger()
    private var sisteDatoLestTotalt = AtomicReference(LocalDate.fromEpochDays(0))

    override val coroutineContext: CoroutineContext
        get() = Dispatchers.IO + job

    init {
        Runtime.getRuntime().addShutdownHook(Thread(this::cancel))
    }

    fun create(
        kafka: Kafka,
        salesforceAktivitetService: SalesforceAktivitetService,
        dryRun: Boolean,
    ) {
        logger.info("Reimport: Creating kafka consumer job for topic '${topic.navn}' i groupId '${topic.konsumentGruppe}'")
        this.job = Job()
        this.kafka = kafka
        this.salesforceAktivitetService = salesforceAktivitetService
        this.kafkaConsumer = KafkaConsumer(
            this.kafka.consumerProperties(consumerGroupId = topic.konsumentGruppe),
            StringDeserializer(),
            StringDeserializer(),
        )
        logger.info("Reimport: Created kafka consumer job for topic '${topic.navn}' i groupId '${topic.konsumentGruppe}'")
        this.dryRun = dryRun
    }

    fun run() {
        launch {
            kafkaConsumer.use { consumer ->
                try {
                    var sisteDatoLest = LocalDate.fromEpochDays(0)
                    val sisteDatoMedUlest = LocalDate(2026, 11, 4)
                    consumer.subscribe(listOf(topic.navn))
                    logger.info("Reimport: Kafka consumer subscribed to topic '${topic.navn}' of groupId '${topic.konsumentGruppe}' )' in $consumer")

                    if (kafka.ikkeKonsumerMeldinger) {
                        logger.warn(
                            "Reimport: Kommer IKKE til å konsumere meldinger fra topic ${topic.navn}",
                        )
                    }
                    while (job.isActive && sisteDatoLest <= sisteDatoMedUlest) {
                        delay(duration = kafka.consumerLoopDelay.milliseconds)
                        if (kafka.ikkeKonsumerMeldinger) {
                            continue
                        }
                        try {
                            val records = consumer.poll(Duration.ofSeconds(1))
                            if (!records.isEmpty) {
                                try {
                                    val aktiviteter = records.mapNotNull {
                                        try {
                                            antallAktiviteterLestTotalt.incrementAndGet()
                                            json.decodeFromString<SalesforceAktivitetDto>(it.value())
                                        } catch (e: SerializationException) {
                                            logger.warn("Reimport: Klarte ikke å dekode aktivitet med nøkkel ${it.key()}", e)
                                            null
                                        } catch (e: IllegalArgumentException) {
                                            logger.warn("Reimport: Aktivitet med nøkkel ${it.key()} er feil formatert", e)
                                            null
                                        }
                                    }.filter { aktivitet ->
                                        !aktivitet.IACaseNumber__c.isNullOrBlank()
                                    }.onEach {
                                        if (!dryRun) {
                                            logger.info("Reimport: Forsøker å lagre aktivitet: ${it.Id__c}")
                                            salesforceAktivitetService.håndterAktivitet(it)
                                        } else {
                                            logger.info("Reimport, dry run: Vellykket dekoding av aktivitet: ${it.Id__c}")
                                        }
                                        antallAktiviteterLestVellykket.incrementAndGet()
                                        sisteDatoLest = ZonedDateTime.parse(it.LastModifiedDate__c).toLocalDateTime().toLocalDate().toKotlinLocalDate()
                                        sisteDatoLestTotalt.getAndUpdate { prev -> if (sisteDatoLest > prev) sisteDatoLest else prev }
                                    }

                                    logger.info(
                                        "Reimport: Behandlet ${records.count()} aktiviteter i topic '${topic.navn}'). ${aktiviteter.size} er knyttet til et saksnr. Nyeste dato er $sisteDatoLest. Totalt behandlet: ${antallAktiviteterLestTotalt.get()}. Behandlet vellykket: ${antallAktiviteterLestVellykket.get()}",
                                    )
                                } catch (e: Exception) {
                                    logger.warn("Reimport: Fikk feilmelding ved lagring av aktivitet; ${e.message}", e)
                                }
                            }
                        } catch (e: RetriableException) {
                            logger.warn("Reimport: Had a retriable exception in $consumer (topic '${topic.navn}'), retrying", e)
                        }
                    }
                } catch (e: WakeupException) {
                    logger.info("Reimport: $consumer (topic '${topic.navn}')  is waking up", e)
                } catch (e: CancellationException) {
                    logger.info("Reimport: $consumer (topic '${topic.navn}')  is shutting down...", e)
                } catch (e: Exception) {
                    logger.error("Reimport: Exception is shutting down kafka listener $consumer (topic '${topic.navn}')", e)
                    throw e
                }
            }
        }
    }

    fun hentAntallVellykketBehandlet() = antallAktiviteterLestVellykket.get()

    fun hentAntallBehandletTotalt() = antallAktiviteterLestTotalt.get()

    fun hentSisteDatoBehandlet() = sisteDatoLestTotalt.get()

    private fun cancel() =
        runBlocking {
            logger.info("Reimport: Stopping kafka consumer job for topic '${topic.navn}'")
            kafkaConsumer.wakeup()
            job.cancelAndJoin()
            logger.info("Reimport: Stopped kafka consumer job for topic '${topic.navn}'")
        }

    private fun isRunning() = job.isActive

    override fun helse() = if (isRunning()) Helse.UP else Helse.DOWN

    companion object {
        private val logger: Logger = LoggerFactory.getLogger(this::class.java)
    }
}
