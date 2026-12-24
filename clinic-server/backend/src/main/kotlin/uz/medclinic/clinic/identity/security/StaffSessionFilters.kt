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
 * A screen lock is kept in the server session, not only in the browser: while it is set, the API answers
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
 * Refuses a locked session. Owner (2026-12-24): nothing locks the screen by itself any more (no idle minutes, in the
 * browser or here); a person stays signed in until they sign out or the session limits end it.
 */
class ScreenLockFilter(private val problems: ProblemWriter) : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (currentStaff() != null && request.requestURI.startsWith("/api/") && request.requestURI !in ALLOWED &&
            ScreenLock.isLocked(request)
        ) {
            problems.write(response, HttpStatus.LOCKED, "auth.screen_locked")
            return
        }
        chain.doFilter(request, response)
    }

    companion object {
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
