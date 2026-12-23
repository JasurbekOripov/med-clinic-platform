package uz.medclinic.clinic.inpatient.api

import java.util.UUID

/** Beds in active wards and how many are taken right now. */
data class BedOccupancy(val occupied: Int, val total: Int)

/** The bed-day services (visit item ids) of the stays a doctor sent in, whatever their payment state. */
data class DoctorBedDays(val doctorId: UUID, val itemIds: Set<UUID>)

interface InpatientQueries {
    fun occupancy(): BedOccupancy

    /** Per doctor, the bed-day items of every stay they sent in (owner, 2026-12-23): their inpatient pay is counted on those paid. */
    fun bedDaysByDoctor(): List<DoctorBedDays>
}
