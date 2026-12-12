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
import uz.medclinic.clinic.lab.application.LabSectionService
import uz.medclinic.clinic.lab.domain.LabSection
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.platform.domain.ValidationException
import java.util.UUID

data class LabSectionResponse(val id: UUID, val name: String, val active: Boolean, val serviceGroupId: UUID?, val version: Int) {
    constructor(s: LabSection) : this(s.id, s.name, s.active, s.serviceGroupId, s.version)
}

data class LabSectionRequest(@field:Size(max = 200) val name: String?, val active: Boolean = true, val version: Int? = null)

@RestController
@RequestMapping("/api/v1/lab/sections")
class LabSectionController(private val sections: LabSectionService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_LAB_READ)
    fun list() = sections.list().map(::LabSectionResponse)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun create(@Valid @RequestBody body: LabSectionRequest) = LabSectionResponse(sections.create(body.name, body.active))

    @PutMapping("/{id}")
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun update(@PathVariable id: UUID, @Valid @RequestBody body: LabSectionRequest) =
        LabSectionResponse(sections.update(id, body.version ?: throw ValidationException("version", "validation.not_null"), body.name, body.active))

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun delete(@PathVariable id: UUID, @RequestParam version: Int) = sections.delete(id, version)
}
