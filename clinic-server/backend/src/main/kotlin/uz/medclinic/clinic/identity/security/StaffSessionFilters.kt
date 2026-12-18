package uz.medclinic.clinic.identity.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import uz.medclinic.platform.web.ProblemWriter
import java.time.Clock
import java.time.Duration

private fun currentStaff(): StaffPrincipal? = SecurityContextHolder.getContext().authentication?.principal as? StaffPrincipal

/** Ends sessions older than the absolute lifetime, even if they were used continuously. */
class AbsoluteSessionTimeoutFilter(
    private val maxAge: Duration,
    private val clock: Clock,
    private val problems: ProblemWriter,
) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val principal = currentStaff()
        if (principal != null && principal.authenticatedAt.plus(maxAge).isBefore(clock.instant())) {
            request.getSession(false)?.invalidate()
            SecurityContextHolder.clearContext()
            problems.write(response, HttpStatus.UNAUTHORIZED, "auth.session_expired")
            return
        }
        chain.doFilter(request, response)
    }
}

/**
 * The idle screen lock is kept in the server session, not only in the browser: while it is set, the API answers
 * 423 `auth.screen_locked` to everything except what the lock screen itself needs (who is locked, sign in again,
 * sign out). Reloading the page therefore shows the lock again instead of the data behind it. Signing in starts a
 * new session, which clears the lock.
 */
object ScreenLock {
    const val SESSION_ATTRIBUTE = "clinic.screenLocked"

    fun isLocked(request: HttpServletRequest): Boolean = request.getSession(false)?.getAttribute(SESSION_ATTRIBUTE) == true

    fun lock(request: HttpServletRequest) = request.getSession(true).setAttribute(SESSION_ATTRIBUTE, true)
}

/**
 * Also locks on the server alone (owner's decision, 2026-12-18): a session that sent nothing for the clinic's idle
 * minutes plus [GRACE] is locked at its next request — e.g. the tab was closed, or the PC slept, before the browser's
 * timer fired. Any API request counts as activity: an open console asks for the license status every minute (only
 * while the tab is visible), and the browser's own timer locks an open tab whose user is away.
 */
class ScreenLockFilter(
    private val problems: ProblemWriter,
    private val idleMinutes: () -> Int,
    private val clock: Clock,
) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (currentStaff() != null && request.requestURI.startsWith("/api/")) trackActivity(request)
        if (currentStaff() != null && request.requestURI.startsWith("/api/") && request.requestURI !in ALLOWED &&
            ScreenLock.isLocked(request)
        ) {
            problems.write(response, HttpStatus.LOCKED, "auth.screen_locked")
            return
        }
        chain.doFilter(request, response)
    }

    private fun trackActivity(request: HttpServletRequest) {
        val session = request.getSession(false) ?: return
        if (ScreenLock.isLocked(request)) return
        val now = clock.millis()
        val last = session.getAttribute(LAST_ACTIVITY) as? Long
        val limit = Duration.ofMinutes(idleMinutes().toLong()).plus(GRACE).toMillis()
        when {
            last != null && now - last > limit -> ScreenLock.lock(request)
            last == null || now - last >= WRITE_EVERY.toMillis() -> session.setAttribute(LAST_ACTIVITY, now)
        }
    }

    companion object {
        const val LAST_ACTIVITY = "clinic.lastActivityAt"

        /** More than the console's one-minute license check, so an open, visible tab never trips the server lock. */
        val GRACE: Duration = Duration.ofMinutes(2)

        /** Fewer session writes: the activity time only needs minute precision. */
        private val WRITE_EVERY: Duration = Duration.ofSeconds(20)

        // The setup status is read before anything else on every page load: refused, a reload showed only the error
        // instead of the lock screen (2026-12-17).
        private val ALLOWED = setOf(
            "/api/v1/auth/me", "/api/v1/auth/login", "/api/v1/auth/logout", "/api/v1/auth/lock", "/api/v1/auth/csrf",
            "/api/v1/license/status", "/api/v1/settings/public", "/api/v1/settings/logo", "/api/v1/setup/status",
        )
    }
}

/** While a temporary password is in use, only the endpoints needed to replace it are reachable. */
class PasswordChangeRequiredFilter(private val problems: ProblemWriter) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val principal = currentStaff()
        if (principal != null && principal.mustChangePassword && request.requestURI.startsWith("/api/") &&
            request.requestURI !in ALLOWED
        ) {
            problems.write(response, HttpStatus.FORBIDDEN, "auth.password_change_required")
            return
        }
        chain.doFilter(request, response)
    }

    private companion object {
        val ALLOWED = setOf("/api/v1/auth/me", "/api/v1/auth/password", "/api/v1/auth/logout", "/api/v1/auth/csrf", "/api/v1/license/status")
    }
}
