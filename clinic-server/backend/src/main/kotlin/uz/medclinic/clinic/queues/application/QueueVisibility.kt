package uz.medclinic.clinic.queues.application

import uz.medclinic.clinic.queues.domain.Queue
import uz.medclinic.clinic.shared.CurrentPermissions
import uz.medclinic.clinic.shared.Permission
import uz.medclinic.platform.security.CurrentActor
import java.util.UUID

/**
 * Who may see which queue. Staff who send patients to rooms (registration) or set queues up (Admin) see every queue;
 * everyone else — doctors, lab, nurses — sees room queues and their own doctor's queue, never another doctor's
 * queue with its name and patients.
 */
internal object QueueVisibility {
    fun seesAll(): Boolean = CurrentPermissions.hasAny(Permission.VISIT_CREATE, Permission.SETTINGS_MANAGE)

    fun filter(all: List<Queue>): List<Queue> {
        if (seesAll()) return all
        val me = CurrentActor.staffId()
        return all.filter { visible(it, me) }
    }

    fun canSee(queue: Queue): Boolean = seesAll() || visible(queue, CurrentActor.staffId())

    private fun visible(queue: Queue, me: UUID): Boolean = queue.details.doctorId == null || queue.details.doctorId == me
}
