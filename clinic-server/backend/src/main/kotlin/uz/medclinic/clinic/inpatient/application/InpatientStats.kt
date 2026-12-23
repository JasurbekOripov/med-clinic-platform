package uz.medclinic.clinic.inpatient.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.inpatient.api.BedOccupancy
import uz.medclinic.clinic.inpatient.api.DoctorBedDays
import uz.medclinic.clinic.inpatient.api.InpatientQueries
import uz.medclinic.clinic.inpatient.domain.StayRepository
import uz.medclinic.clinic.inpatient.domain.WardRepository
import uz.medclinic.clinic.visits.api.VisitOrdering

@Component
class InpatientStats(private val wards: WardRepository, private val stays: StayRepository, private val visits: VisitOrdering) : InpatientQueries {
    @Transactional(readOnly = true)
    override fun occupancy(): BedOccupancy {
        val active = wards.findAll().filter { it.active && it.deletedAt == null }
        val activeIds = active.map { it.id }.toSet()
        return BedOccupancy(stays.current().count { it.wardId in activeIds }, active.sumOf { it.beds })
    }

    @Transactional(readOnly = true)
    override fun bedDaysByDoctor(): List<DoctorBedDays> =
        stays.withDoctor().groupBy { it.doctorId!! }.map { (doctor, list) ->
            DoctorBedDays(doctor, list.flatMapTo(mutableSetOf()) { s -> visits.items(s.visitId).filter { it.serviceId == s.serviceId }.map { it.itemId } })
        }
}
