package uz.medclinic.clinic.inpatient.api

/** Beds in active wards and how many are taken right now. */
data class BedOccupancy(val occupied: Int, val total: Int)

interface InpatientQueries {
    fun occupancy(): BedOccupancy
}
