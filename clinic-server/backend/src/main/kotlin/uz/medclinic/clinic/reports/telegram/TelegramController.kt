package uz.medclinic.clinic.reports.telegram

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
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import uz.medclinic.clinic.shared.CurrentPermissions
import uz.medclinic.clinic.shared.Permission
import uz.medclinic.clinic.shared.Permissions
import uz.medclinic.common.TashkentTime
import uz.medclinic.platform.domain.ValidationException
import uz.medclinic.platform.security.CurrentActor
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.util.UUID

data class RecipientResponse(val id: UUID, val staffName: String, val mine: Boolean, val linkedAt: Instant)

/** Never includes the token itself: only whether one is set and which bot it belongs to. */
data class TelegramStatusResponse(
    val configured: Boolean,
    val botUsername: String?,
    val enabled: Boolean,
    val dailyTime: String,
    val lastOkAt: Instant?,
    val lastError: String?,
    val recipients: List<RecipientResponse>,
)

data class TokenRequest(@field:Size(max = 100) val token: String?)

data class ScheduleRequest(val enabled: Boolean = true, @field:Size(max = 5) val dailyTime: String?)

data class LinkCodeRequest(@field:Size(max = 8) val language: String? = null)

data class LinkCodeResponse(val code: String, val botUsername: String, val link: String, val expiresAt: Instant)

/** The Telegram report bot: the Admin connects the bot; anyone allowed to see reports links their own chat. */
@RestController
@RequestMapping("/api/v1/reports/telegram")
class TelegramController(private val telegram: TelegramService, private val clock: Clock) {
    @GetMapping
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun status(): TelegramStatusResponse {
        val s = telegram.status()
        val me = CurrentActor.get().actorId
        val admin = CurrentPermissions.hasAny(Permission.SETTINGS_MANAGE)
        return TelegramStatusResponse(
            s.configured, s.botUsername, s.enabled, s.dailyTime.toString(), s.lastOkAt, s.lastError,
            // Others see only their own link; the Admin sees everyone who receives reports.
            s.recipients.filter { admin || it.staffId == me }.map { RecipientResponse(it.id, it.staffName, it.staffId == me, it.linkedAt) },
        )
    }

    @PutMapping("/token")
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun setToken(@Valid @RequestBody body: TokenRequest) = telegram.setToken(body.token)

    @DeleteMapping("/token")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun removeToken() = telegram.removeToken()

    @PutMapping("/schedule")
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun schedule(@Valid @RequestBody body: ScheduleRequest) {
        val time = body.dailyTime?.let { runCatching { LocalTime.parse(it) }.getOrElse { throw ValidationException("dailyTime", "validation.invalid") } }
        telegram.setSchedule(body.enabled, time)
    }

    @PostMapping("/link-code")
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun linkCode(@Valid @RequestBody body: LinkCodeRequest): LinkCodeResponse {
        val (code, bot) = telegram.linkCode(body.language)
        return LinkCodeResponse(code.code, bot, "https://t.me/$bot?start=${code.code}", code.expiresAt)
    }

    @DeleteMapping("/recipients/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(Permissions.HAS_REPORTS_VIEW)
    fun unlink(@PathVariable id: UUID) = telegram.unlink(id, CurrentPermissions.hasAny(Permission.SETTINGS_MANAGE))

    /** Sends today's summary to everyone linked now; returns how many received it. */
    @PostMapping("/send-now")
    @PreAuthorize(Permissions.HAS_SETTINGS_MANAGE)
    fun sendNow(): Map<String, Int> = mapOf("sent" to telegram.sendNow(TashkentTime.dateOf(clock.instant())))
}
