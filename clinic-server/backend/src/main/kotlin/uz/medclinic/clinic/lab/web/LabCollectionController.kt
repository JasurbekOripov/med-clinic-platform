package uz.medclinic.clinic.lab.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.lab.application.CollectionVisit
import uz.medclinic.clinic.lab.application.LabCollectionService
import uz.medclinic.clinic.lab.application.SampleLabel
import uz.medclinic.clinic.lab.domain.ResultStatus
import uz.medclinic.clinic.lab.domain.TubeColor
import uz.medclinic.clinic.lab.domain.TubeToCollect
import uz.medclinic.clinic.shared.Permissions
import java.time.Instant
import java.util.UUID

data class TubeResponse(
    /** Null: the forms of these tests have no tube set. */
    val tubeTypeId: UUID?,
    val tubeName: String?,
    val color: TubeColor?,
    val resultIds: List<UUID>,
    val services: List<String>,
    val collected: Boolean,
    val collectedAt: Instant?,
    val collectedByName: String?,
    /** Unmarking is possible only while the lab has not started on any of these tests. */
    val canUndo: Boolean,
    /** The lab asked for a new sample: why ("gemoliz"), so the nurse knows; null = first time. */
    val retakeReason: String?,
) {
    constructor(t: TubeToCollect) : this(
        t.tube?.id, t.tube?.name, t.tube?.color, t.results.map { it.id }, t.results.flatMap { r -> r.items.map { it.serviceName } },
        t.collected, t.results.mapNotNull { it.collectedAt }.minOrNull(), t.results.firstNotNullOfOrNull { it.collectedByName },
        t.collected && t.results.all { it.status == ResultStatus.WAITING },
        t.results.firstNotNullOfOrNull { r -> r.retakeReason?.takeIf { r.collectedAt == null } },
    )
}

data class CollectionVisitResponse(val visitId: UUID, val patient: LabPatient?, val since: Instant, val tubes: List<TubeResponse>) {
    constructor(v: CollectionVisit) : this(v.visitId, v.patient?.let(::LabPatient), v.since, v.tubes.map(::TubeResponse))
}

/** One tube label as printed: the patient, the barcode number of the tube, the section and tube, the tests, who took it. */
data class SampleLabelResponse(
    val sampleNo: Long,
    val lastName: String?,
    val firstName: String?,
    val cardNo: Long?,
    val sectionName: String?,
    val tubeName: String?,
    val color: TubeColor?,
    val services: List<String>,
    val collectedAt: Instant?,
    /** Who took the sample; null before the tube is marked collected. */
    val collectedByName: String?,
    val resultIds: List<UUID>,
) {
    constructor(l: SampleLabel) : this(
        l.sampleNo, l.patient?.lastName, l.patient?.firstName, l.patient?.cardNo, l.sectionName, l.tube?.name, l.tube?.color, l.services,
        l.collectedAt, l.collectedByName, l.results,
    )
}

data class CollectRequest(@field:Size(min = 1, max = 100) val resultIds: Set<UUID> = emptySet())

/** The collection point: who still has to give a sample, in which tubes. */
@RestController
@RequestMapping("/api/v1/lab/collection")
class LabCollectionController(private val collection: LabCollectionService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_SAMPLE_COLLECT)
    fun list() = collection.list().map(::CollectionVisitResponse)

    @PostMapping
    @PreAuthorize(Permissions.HAS_SAMPLE_COLLECT)
    fun collect(@Valid @RequestBody body: CollectRequest): List<CollectionVisitResponse> {
        collection.collect(body.resultIds)
        return list()
    }

    /** Labels for these tubes (numbers given on first print, the same on a reprint). */
    @PostMapping("/labels")
    @PreAuthorize(Permissions.HAS_SAMPLE_COLLECT)
    fun labels(@Valid @RequestBody body: CollectRequest) = collection.labels(body.resultIds).map(::SampleLabelResponse)

    @PostMapping("/undo")
    @PreAuthorize(Permissions.HAS_SAMPLE_COLLECT)
    fun undo(@Valid @RequestBody body: CollectRequest): List<CollectionVisitResponse> {
        collection.undo(body.resultIds)
        return list()
    }
}
