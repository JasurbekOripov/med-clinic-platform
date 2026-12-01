package uz.medclinic.clinic.visits.infrastructure

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.visits.api.AgentReferral
import uz.medclinic.clinic.visits.api.VisitReports
import uz.medclinic.clinic.visits.api.VisitStats
import uz.medclinic.platform.persistence.toDb
import uz.medclinic.platform.persistence.uuid
import java.time.Instant

/**
 * A referral earns the agent's fee (copied onto the visit at registration) once the visit is paid: it counts in the
 * period of its first payment, and not at all when every paid service was refunded.
 */
@Repository
@Transactional(readOnly = true)
class JdbcVisitReports(private val jdbc: JdbcClient) : VisitReports {
    override fun agentReferrals(from: Instant, to: Instant): List<AgentReferral> =
        jdbc.sql(
            """
            with paid as (
              select v.id, v.agent_id, v.agent_name, v.agent_fee, min(i.paid_at) as first_paid,
                     bool_or(i.status = 'PAID') as still_paid
              from visit v join visit_item i on i.visit_id = v.id
              where v.agent_id is not null and i.paid_at is not null
              group by v.id
            )
            select agent_id, max(agent_name) as agent_name, count(*) as visits, coalesce(sum(agent_fee), 0) as owed
            from paid
            where still_paid and first_paid >= :f and first_paid < :t
            group by agent_id
            order by owed desc
            """,
        ).param("f", from.toDb()).param("t", to.toDb()).query { rs, _ ->
            AgentReferral(rs.uuid("agent_id"), rs.getString("agent_name"), rs.getInt("visits"), rs.getLong("owed"))
        }.list()

    override fun stats(from: Instant, to: Instant): VisitStats =
        jdbc.sql(
            """
            select count(distinct v.id) as visits, count(distinct v.patient_id) as patients
            from visit v join visit_item i on i.visit_id = v.id
            where i.paid_at >= :f and i.paid_at < :t
            """,
        ).param("f", from.toDb()).param("t", to.toDb()).query { rs, _ -> VisitStats(rs.getInt("visits"), rs.getInt("patients")) }.single()
}
