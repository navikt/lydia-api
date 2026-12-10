package no.nav.lydia.integrasjoner.jobblytter

import ia.felles.integrasjoner.jobbsender.Jobb
import ia.felles.integrasjoner.jobbsender.Jobb.engangsJobb
import ia.felles.integrasjoner.jobbsender.Jobb.fullforKartleggingEtter24t
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakEksport
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakSamarbeidBigQueryEksport
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakSamarbeidEksport
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakSamarbeidEksportEttSamarbeid
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakSamarbeidsplanBigqueryEksport
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakSamarbeidsplanEksport
import ia.felles.integrasjoner.jobbsender.Jobb.iaSakStatistikkEksport
import ia.felles.integrasjoner.jobbsender.Jobb.materializedViewOppdatering
import ia.felles.integrasjoner.jobbsender.Jobb.næringsImport
import ia.felles.integrasjoner.jobbsender.Jobb.prosesserPlanlagteHendelser
import ia.felles.integrasjoner.jobbsender.Jobb.spørreundersøkelseBigQueryEksport
import ia.felles.integrasjoner.jobbsender.JobbInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import no.nav.lydia.Kafka
import no.nav.lydia.Topic
import no.nav.lydia.appstatus.HelseMonitor
import no.nav.lydia.integrasjoner.kartlegging.MaskineltFullførKartleggingEtterFrist
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitetReimportConsumer
import no.nav.lydia.integrasjoner.salesforce.aktiviteter.SalesforceAktivitetService
import no.nav.lydia.integrasjoner.ssb.NæringsDownloader
import no.nav.lydia.kartlegging.SpørreundersøkelseBigqueryEksporterer
import no.nav.lydia.prioritering.StatistikkViewOppdaterer
import no.nav.lydia.prioritering.virksomhet.VirksomhetService
import no.nav.lydia.samarbeid.SamarbeidBigqueryEksporterer
import no.nav.lydia.samarbeid.SamarbeidKafkaEksporterer
import no.nav.lydia.samarbeidsperiode.IASakEksporterer
import no.nav.lydia.samarbeidsperiode.IASakService
import no.nav.lydia.samarbeidsplan.SamarbeidsplanBigqueryEksporterer
import no.nav.lydia.samarbeidsplan.SamarbeidsplanKafkaEksporterer
import no.nav.lydia.tilstandsmaskin.TilstandVirksomhetOppdaterer
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.consumer.OffsetAndMetadata
import org.apache.kafka.common.TopicPartition
import org.apache.kafka.common.errors.RetriableException
import org.apache.kafka.common.errors.WakeupException
import org.apache.kafka.common.serialization.StringDeserializer
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.time.Duration
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

object Jobblytter : CoroutineScope {
    private val logger: Logger = LoggerFactory.getLogger(this::class.java)
    private val jsonIgnoreUnknownKeys = Json { ignoreUnknownKeys = true }
    private lateinit var job: Job
    private lateinit var kafka: Kafka

    private lateinit var kafkaConsumer: KafkaConsumer<String, String>
    private lateinit var iaSakEksporterer: IASakEksporterer
    private lateinit var næringsDownloader: NæringsDownloader
    private lateinit var statistikkViewOppdaterer: StatistikkViewOppdaterer
    private lateinit var samarbeidsplanKafkaEksporterer: SamarbeidsplanKafkaEksporterer
    private lateinit var samarbeidBigqueryEksporterer: SamarbeidBigqueryEksporterer
    private lateinit var samarbeidsplanBigqueryEksporterer: SamarbeidsplanBigqueryEksporterer
    private lateinit var spørreundersøkelseBigqueryEksporterer: SpørreundersøkelseBigqueryEksporterer
    private lateinit var samarbeidKafkaEksporterer: SamarbeidKafkaEksporterer
    private lateinit var tilstandVirksomhetOppdaterer: TilstandVirksomhetOppdaterer
    private lateinit var virksomhetService: VirksomhetService
    private lateinit var iaSakService: IASakService
    private lateinit var maskineltFullførKartleggingEtterFrist: MaskineltFullførKartleggingEtterFrist
    private lateinit var salesforceAktivitetService: SalesforceAktivitetService
    private val topic = Topic.JOBBLYTTER_TOPIC

    override val coroutineContext: CoroutineContext
        get() = Dispatchers.IO + job

    init {
        Runtime.getRuntime().addShutdownHook(Thread(Jobblytter::cancel))
    }

    fun create(
        kafka: Kafka,
        iaSakEksporterer: IASakEksporterer,
        næringsDownloader: NæringsDownloader,
        statistikkViewOppdaterer: StatistikkViewOppdaterer,
        samarbeidsplanKafkaEksporterer: SamarbeidsplanKafkaEksporterer,
        samarbeidBigqueryEksporterer: SamarbeidBigqueryEksporterer,
        samarbeidsplanBigqueryEksporterer: SamarbeidsplanBigqueryEksporterer,
        spørreundersøkelseBigqueryEksporterer: SpørreundersøkelseBigqueryEksporterer,
        samarbeidKafkaEksporterer: SamarbeidKafkaEksporterer,
        tilstandVirksomhetOppdaterer: TilstandVirksomhetOppdaterer,
        virksomhetService: VirksomhetService,
        iaSakService: IASakService,
        maskineltFullførKartleggingEtterFrist: MaskineltFullførKartleggingEtterFrist,
        salesforceAktivitetService: SalesforceAktivitetService,
    ) {
        logger.info("Creating kafka consumer job for ${topic.navn}")
        job = Job()
        Jobblytter.kafka = kafka

        kafkaConsumer = KafkaConsumer(
            Jobblytter.kafka.consumerProperties(consumerGroupId = topic.konsumentGruppe),
            StringDeserializer(),
            StringDeserializer(),
        )
        this.iaSakEksporterer = iaSakEksporterer
        this.næringsDownloader = næringsDownloader
        this.statistikkViewOppdaterer = statistikkViewOppdaterer
        this.samarbeidsplanKafkaEksporterer = samarbeidsplanKafkaEksporterer
        this.samarbeidBigqueryEksporterer = samarbeidBigqueryEksporterer
        this.samarbeidsplanBigqueryEksporterer = samarbeidsplanBigqueryEksporterer
        this.spørreundersøkelseBigqueryEksporterer = spørreundersøkelseBigqueryEksporterer
        this.samarbeidKafkaEksporterer = samarbeidKafkaEksporterer
        this.tilstandVirksomhetOppdaterer = tilstandVirksomhetOppdaterer
        this.virksomhetService = virksomhetService
        this.iaSakService = iaSakService
        this.maskineltFullførKartleggingEtterFrist = maskineltFullførKartleggingEtterFrist
        this.salesforceAktivitetService = salesforceAktivitetService

        logger.info("Created kafka consumer job for ${topic.navn}")
    }

    fun run() {
        launch {
            kafkaConsumer.use { consumer ->
                try {
                    consumer.subscribe(listOf(topic.navn))
                    logger.info("Kafka consumer subscribed to ${topic.navn}")
                    while (job.isActive) {
                        val records = consumer.poll(Duration.ofSeconds(1))
                        records.forEach { record ->
                            val perRecordOffset: Map<TopicPartition, OffsetAndMetadata> = mapOf(
                                TopicPartition(record.topic(), record.partition()) to
                                    OffsetAndMetadata(record.offset() + 1),
                            )
                            try {
                                val header = jsonIgnoreUnknownKeys.decodeFromString<JobbMeldingHeader>(record.value())
                                if (header.applikasjon != "lydia-api") {
                                    consumer.commitSync(perRecordOffset)
                                    logger.info(
                                        "Ignorerer melding adressert til '${header.applikasjon}', forventet 'lydia-api' (offset ${record.offset()}). " +
                                            "Committer offset.",
                                    )
                                    return@forEach
                                }
                                val jobInfo = jsonIgnoreUnknownKeys.decodeFromString<SerializableJobbInfo>(record.value())
                                if (jobInfo.jobb.name != record.key()) {
                                    logger.warn(
                                        "Mottok melding med nøkkel ${record.key()} og verdi ${record.value()} fra topic ${record.topic()}, men jobInfo.job er ${jobInfo.jobb}",
                                    )
                                } else {
                                    consumer.commitSync(perRecordOffset)
                                    logger.info("Starter jobb $jobInfo")
                                    when (jobInfo.jobb) {
                                        engangsJobb -> {
                                            if (jobInfo.parameter.isNullOrEmpty()) {
                                                logger.warn("Forsøkte å starte jobb 'engangsJobb' med null/empty parameter. Avslutter")
                                            } else {
                                                val dryRun = jobInfo.parameter != "GO!"
                                                logger.info("Oppretter consumer for reimport av aktiviteter; dry run: $dryRun")
                                                SalesforceAktivitetReimportConsumer().apply {
                                                    create(
                                                        kafka,
                                                        salesforceAktivitetService = salesforceAktivitetService,
                                                        dryRun = dryRun,
                                                    )
                                                    run()
                                                }
                                            }
                                        }

                                        fullforKartleggingEtter24t -> {
                                            if (jobInfo.parameter.isNullOrEmpty()) {
                                                logger.warn("Forsøkte å starte jobb 'fullforKartleggingEtter24t' med null/empty parameter. Avslutter")
                                            } else {
                                                val kartleggingId = jobInfo.parameter
                                                maskineltFullførKartleggingEtterFrist.fullfør(parameter = kartleggingId)
                                            }
                                        }

                                        iaSakEksport -> {
                                            iaSakEksporterer.eksporter()
                                        }

                                        iaSakStatistikkEksport -> {
                                            logger.warn("Jobben 'iaSakStatistikkEksport' skal ikke brukes lenger. Vil ikke gjennomføre.")
                                        }

                                        næringsImport -> {
                                            næringsDownloader.lastNedNæringer()
                                        }

                                        materializedViewOppdatering -> {
                                            statistikkViewOppdaterer.oppdaterStatistikkView()
                                        }

                                        iaSakSamarbeidsplanEksport -> {
                                            samarbeidsplanKafkaEksporterer.eksporter()
                                        }

                                        iaSakSamarbeidEksport -> {
                                            samarbeidKafkaEksporterer.eksporterAlleSamarbeid()
                                        }

                                        iaSakSamarbeidEksportEttSamarbeid -> {
                                            if (jobInfo.parameter.isNullOrEmpty()) {
                                                logger.warn(
                                                    "Forsøkte å starte jobb 'iaSakSamarbeidEksportEttSamarbeid' med null/empty parameter. " +
                                                        "Forventer et samarbeidId. Avslutter",
                                                )
                                            } else {
                                                val samarbeidId = jobInfo.parameter
                                                samarbeidKafkaEksporterer.eksporterEnkeltSamarbeid(samarbeidIdAsString = samarbeidId)
                                            }
                                        }

                                        iaSakSamarbeidBigQueryEksport -> {
                                            samarbeidBigqueryEksporterer.eksporter()
                                        }

                                        iaSakSamarbeidsplanBigqueryEksport -> {
                                            samarbeidsplanBigqueryEksporterer.eksporter()
                                        }

                                        spørreundersøkelseBigQueryEksport -> {
                                            spørreundersøkelseBigqueryEksporterer.eksporter()
                                        }

                                        prosesserPlanlagteHendelser -> {
                                            tilstandVirksomhetOppdaterer.oppdaterTilstandVirksomhet()
                                        }

                                        else -> {
                                            logger.info("Jobb '${jobInfo.jobb}' ignorert")
                                        }
                                    }
                                    logger.info("Jobb '${jobInfo.jobb}' ferdig")
                                }
                            } catch (e: Exception) {
                                logger.warn(
                                    "Hopper over melding på offset ${record.offset()} fra topic ${record.topic()} pga feil: ${e.message}",
                                )
                                consumer.commitSync(perRecordOffset)
                            }
                        }
                    }
                } catch (e: RetriableException) {
                    logger.error("Kafka consumer got retriable exception", e)
                } catch (e: WakeupException) {
                    logger.info("$consumer (topic '${topic.navn}')  is waking up", e)
                } catch (e: CancellationException) {
                    logger.info("$consumer (topic '${topic.navn}')  is shutting down...", e)
                } catch (e: Exception) {
                    logger.error("Exception is shutting down kafka listener $consumer (topic '${topic.navn}')", e)
                    throw e
                }
            }
        }
    }

    @Serializable
    data class SerializableJobbInfo(
        override val jobb: Jobb,
        override val tidspunkt: String,
        override val parameter: String? = "",
        override val applikasjon: String,
    ) : JobbInfo

    @Serializable
    private data class JobbMeldingHeader(
        val jobb: String,
        val applikasjon: String,
    )

    private fun cancel() =
        runBlocking {
            logger.info("Stopping kafka consumer job for topic '${topic.navn}'")
            kafkaConsumer.wakeup()
            job.cancelAndJoin()
            logger.info("Stopped kafka consumer job for topic '${topic.navn}'")
        }
}
