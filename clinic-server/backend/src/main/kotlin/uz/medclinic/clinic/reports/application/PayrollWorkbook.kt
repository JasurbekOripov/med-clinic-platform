package uz.medclinic.clinic.reports.application

import org.apache.poi.xssf.usermodel.XSSFWorkbook
import uz.medclinic.clinic.reports.domain.PayKind
import uz.medclinic.clinic.reports.domain.PayslipLine
import java.io.ByteArrayOutputStream

/** The month's salary sheet as Excel, one row per person and a total row; amounts are whole UZS numbers. */
object PayrollWorkbook {
    private data class Texts(val sheet: String, val head: List<String>, val total: String, val percent: String, val perService: String, val perDay: String)

    private val texts = mapOf(
        "uz-Latn" to Texts("Ish haqi", listOf("Xodim", "Kelishilgan oylik", "Ishlagan kunlar", "Oylik", "Xizmatlar", "Ulush qoidasi", "Ulush", "Statsionar kunlari", "Statsionar qoidasi", "Statsionar ulushi", "Bonus", "Avans", "Jarima", "Toʻlanadi"), "Jami", "%", "har xizmat uchun", "har kun uchun"),
        "uz-Cyrl" to Texts("Иш ҳақи", listOf("Ходим", "Келишилган ойлик", "Ишлаган кунлар", "Ойлик", "Хизматлар", "Улуш қоидаси", "Улуш", "Стационар кунлари", "Стационар қоидаси", "Стационар улуши", "Бонус", "Аванс", "Жарима", "Тўланади"), "Жами", "%", "ҳар хизмат учун", "ҳар кун учун"),
        "ru" to Texts("Зарплата", listOf("Сотрудник", "Оклад по договору", "Отработано дней", "Оклад за дни", "Услуги", "Правило доли", "Доля", "Койко-дни", "Правило стационара", "Доля стационара", "Премия", "Аванс", "Штраф", "К выплате"), "Итого", "%", "за услугу", "за койко-день"),
    )

    fun build(sheet: PayrollSheet, lang: String): ByteArray {
        val tx = texts[lang] ?: texts.getValue("uz-Latn")
        return XSSFWorkbook().use { wb ->
            val s = wb.createSheet("${tx.sheet} ${sheet.month}")
            val bold = wb.createCellStyle().apply { setFont(wb.createFont().apply { bold = true }) }
            s.createRow(0).also { row -> tx.head.forEachIndexed { i, h -> row.createCell(i).apply { setCellValue(h); cellStyle = bold } } }
            val lines = sheet.lines.filter { it.agreed != 0L || it.monthly != 0L || it.share != 0L || it.inpatientShare != 0L || it.bonus != 0L || it.advance != 0L || it.fine != 0L }
            lines.forEachIndexed { r, l ->
                val rule = l.rule?.let { if (it.kind == PayKind.PERCENT) "${it.value} ${tx.percent}" else "${it.value} ${tx.perService}" } ?: ""
                val inpatientRule = l.inpatientRule?.let { if (it.kind == PayKind.PERCENT) "${it.value} ${tx.percent}" else "${it.value} ${tx.perDay}" } ?: ""
                val values: List<Any> = listOf(l.fullName, l.agreed, "${l.daysWorked}/${l.daysInMonth}", l.monthly, l.services.toLong(), rule, l.share, l.inpatientDays.toLong(), inpatientRule, l.inpatientShare, l.bonus, l.advance, l.fine, l.total)
                val row = s.createRow(r + 1)
                values.forEachIndexed { i, v -> row.createCell(i).apply { if (v is Long) setCellValue(v.toDouble()) else setCellValue(v.toString()) } }
            }
            s.createRow(lines.size + 1).also { row ->
                row.createCell(0).apply { setCellValue(tx.total); cellStyle = bold }
                val columns: Map<Int, (PayslipLine) -> Long> = mapOf(
                    3 to { it.monthly }, 6 to { it.share }, 9 to { it.inpatientShare }, 10 to { it.bonus }, 11 to { it.advance }, 12 to { it.fine }, 13 to { it.total },
                )
                columns.forEach { (col, value) -> row.createCell(col).apply { setCellValue(lines.sumOf(value).toDouble()); cellStyle = bold } }
            }
            tx.head.indices.forEach { s.setColumnWidth(it, if (it == 0) 9000 else 4200) }
            s.createFreezePane(0, 1)
            ByteArrayOutputStream().also(wb::write).toByteArray()
        }
    }
}
