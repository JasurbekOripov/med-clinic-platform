package uz.medclinic.clinic.inpatient.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.inpatient.api.BedOccupancy
import uz.medclinic.clinic.inpatient.api.InpatientQueries
import uz.medclinic.clinic.inpatient.domain.StayRepository
import uz.medclinic.clinic.inpatient.domain.WardRepository

@Component
class InpatientStats(private val wards: WardRepository, private val stays: StayRepository) : InpatientQueries {
    @Transactional(readOnly = true)
    override fun occupancy(): BedOccupancy {
        val active = wards.findAll().filter { it.active && it.deletedAt == null }
        val activeIds = active.map { it.id }.toSet()
        return BedOccupancy(stays.current().count { it.wardId in activeIds }, active.sumOf { it.beds })
    }
}
