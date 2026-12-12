package uz.medclinic.clinic.lab.web

import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.catalog.api.LabServiceInfo
import uz.medclinic.clinic.lab.application.LabTemplateService
import uz.medclinic.clinic.lab.domain.FormColumn
import uz.medclinic.clinic.lab.domain.FormRow
import uz.medclinic.clinic.lab.domain.LabTemplate
import uz.medclinic.clinic.lab.domain.PriceMode
import uz.medclinic.clinic.lab.domain.ServiceLink
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.platform.domain.ValidationException
import java.time.Instant
import java.util.UUID

/** A linked service as the form editor shows it: what Reception sees it as and what it costs. */
data class LinkedServiceResponse(val serviceId: UUID, val rowIds: Set<UUID>?, val priceRow: UUID?, val name: String?, val price: Long?, val active: Boolean)

data class LabTemplateResponse(
    val id: UUID,
    val name: String,
    val sectionId: UUID?,
    val tubeTypeId: UUID?,
    /** Each linked service with the rows it fills (rowIds null = the whole form). */
    val services: List<ServiceLink>,
    /** The same services with name, price and whether they are on sale. */
    val prices: List<LinkedServiceResponse>,
    /** FORM / ROWS when the lab prices the form itself; null when services are linked by hand. */
    val priceMode: PriceMode?,
    val rows: List<FormRow>,
    /** Result columns of a multi-column form; empty = one value per row. */
    val columns: List<FormColumn>,
    val versionNo: Int,
    val active: Boolean,
    val updatedAt: Instant,
    val version: Int,
) {
    constructor(t: LabTemplate, info: Map<UUID, LabServiceInfo>) : this(
        t.id, t.name, t.sectionId, t.tubeTypeId, t.services,
        t.services.map { s -> info[s.serviceId].let { LinkedServiceResponse(s.serviceId, s.rowIds, s.priceRow, it?.name, it?.price, it?.active ?: false) } },
        t.priceMode, t.rows, t.columns, t.versionNo, t.active, t.updatedAt, t.version,
    )
}

data class LabTemplateRequest(
    @field:Size(max = 200) val name: String?,
    val sectionId: UUID? = null,
    val tubeTypeId: UUID? = null,
    /** Hand-made links; ignored for a form the lab prices itself (its services follow the rows). */
    @field:Size(max = 200) val services: List<ServiceLink> = emptyList(),
    @field:Size(max = 200) val rows: List<FormRow> = emptyList(),
    @field:Size(max = 8) val columns: List<FormColumn> = emptyList(),
    val active: Boolean = true,
    val version: Int? = null,
)

data class LabPricesRequest(
    val mode: PriceMode?,
    /** FORM: the price of the whole form. */
    val formPrice: Long? = null,
    /** ROWS: price by row or heading id; a row left out is not sold on its own. */
    @field:Size(max = 200) val rowPrices: Map<UUID, Long> = emptyMap(),
    val version: Int? = null,
)

/**
 * Lab result forms: the lab (LAB_TEMPLATES_MANAGE) creates them; lab workers read them to enter results. The lab
 * prices its forms itself (LAB_PRICES_MANAGE, or whoever manages the whole price list).
 */
@RestController
@RequestMapping("/api/v1/lab/templates")
class LabTemplateController(private val templates: LabTemplateService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_LAB_READ)
    fun list(): List<LabTemplateResponse> {
        val all = templates.list()
        val info = templates.servicesOf(all)
        return all.map { LabTemplateResponse(it, info) }
    }

    @GetMapping("/{id}")
    @PreAuthorize(Permissions.HAS_LAB_READ)
    fun get(@PathVariable id: UUID) = response(templates.get(id))

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun create(@Valid @RequestBody body: LabTemplateRequest) =
        response(templates.create(body.name, body.sectionId, body.tubeTypeId, body.services, body.rows, body.columns, body.active))

    @PutMapping("/{id}")
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun update(@PathVariable id: UUID, @Valid @RequestBody body: LabTemplateRequest) = response(
        templates.update(
            id, body.version ?: throw ValidationException("version", "validation.not_null"), body.name, body.sectionId, body.tubeTypeId,
            body.services, body.rows, body.columns, body.active,
        ),
    )

    @PutMapping("/{id}/prices")
    @PreAuthorize(Permissions.HAS_LAB_PRICES)
    fun setPrices(@PathVariable id: UUID, @Valid @RequestBody body: LabPricesRequest) = response(
        templates.setPrices(id, body.version ?: throw ValidationException("version", "validation.not_null"), body.mode, body.formPrice, body.rowPrices),
    )

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun delete(@PathVariable id: UUID, @RequestParam version: Int) = templates.delete(id, version)

    private fun response(t: LabTemplate) = LabTemplateResponse(t, templates.servicesOf(listOf(t)))
}
