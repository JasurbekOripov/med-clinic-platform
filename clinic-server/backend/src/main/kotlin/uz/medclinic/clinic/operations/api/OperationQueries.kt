package uz.medclinic.clinic.operations.api

import java.time.LocalDate

/** How many operations a day has, by status. */
data class OperationCounts(val planned: Int, val done: Int, val cancelled: Int)

interface OperationQueries {
    fun countsOn(day: LocalDate): OperationCounts
}
