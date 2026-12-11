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
import uz.medclinic.clinic.lab.application.LabTubeTypeService
import uz.medclinic.clinic.lab.domain.LabTubeType
import uz.medclinic.clinic.lab.domain.TubeColor
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.platform.domain.ValidationException
import java.util.UUID

data class LabTubeTypeResponse(val id: UUID, val name: String, val color: TubeColor, val active: Boolean, val version: Int) {
    constructor(t: LabTubeType) : this(t.id, t.name, t.color, t.active, t.version)
}

data class LabTubeTypeRequest(@field:Size(max = 200) val name: String?, val color: TubeColor?, val active: Boolean = true, val version: Int? = null)

@RestController
@RequestMapping("/api/v1/lab/tubes")
class LabTubeTypeController(private val tubes: LabTubeTypeService) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_LAB_READ)
    fun list() = tubes.list().map(::LabTubeTypeResponse)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun create(@Valid @RequestBody body: LabTubeTypeRequest) = LabTubeTypeResponse(tubes.create(body.name, body.color, body.active))

    @PutMapping("/{id}")
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun update(@PathVariable id: UUID, @Valid @RequestBody body: LabTubeTypeRequest) = LabTubeTypeResponse(
        tubes.update(id, body.version ?: throw ValidationException("version", "validation.not_null"), body.name, body.color, body.active),
    )

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_LAB_TEMPLATES_MANAGE)
    fun delete(@PathVariable id: UUID, @RequestParam version: Int) = tubes.delete(id, version)
}
