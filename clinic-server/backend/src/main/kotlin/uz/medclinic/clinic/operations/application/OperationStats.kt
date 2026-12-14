package uz.medclinic.clinic.operations.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import uz.medclinic.clinic.operations.api.OperationCounts
import uz.medclinic.clinic.operations.api.OperationQueries
import uz.medclinic.clinic.operations.domain.OperationRepository
import uz.medclinic.clinic.operations.domain.OperationStatus
import uz.medclinic.common.TashkentTime
import java.time.LocalDate

@Component
class OperationStats(private val operations: OperationRepository) : OperationQueries {
    @Transactional(readOnly = true)
    override fun countsOn(day: LocalDate): OperationCounts {
        val list = operations.findBetween(TashkentTime.startOfDay(day), TashkentTime.endOfDayExclusive(day))
        return OperationCounts(
            list.count { it.status == OperationStatus.PLANNED }, list.count { it.status == OperationStatus.DONE },
            list.count { it.status == OperationStatus.CANCELLED },
        )
    }
}
