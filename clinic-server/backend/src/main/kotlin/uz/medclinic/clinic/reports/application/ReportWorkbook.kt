package uz.medclinic.clinic.reports.application

import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import uz.medclinic.clinic.reports.domain.PayKind
import java.io.ByteArrayOutputStream

/**
 * The report as an Excel workbook, headers in the Admin's language. Like printed documents and import templates,
 * spreadsheets are produced on the server; amounts are plain numbers (whole UZS) so Excel can sum them.
 */
object ReportWorkbook {
    private val texts = mapOf(
        "uz-Latn" to Texts(
            listOf("Jami", "Kunlar", "Xizmatlar", "Shifokorlar", "Agentlar"),
            listOf("Koʻrsatkich", "Qiymat"),
            listOf("Toʻlovlar soni", "Naqd", "Karta", "Oʻtkazma", "Jami tushum", "Narx boʻyicha", "Chegirmalar", "Qaytarishlar", "Chiqimlar", "Sof", "Yangi bemorlar", "Tashriflar", "Bemorlar"),
            listOf("Sana", "Naqd", "Karta", "Oʻtkazma", "Jami", "Qaytarishlar", "Chiqimlar"),
            listOf("Xizmat", "Guruh", "Soni", "Narx boʻyicha", "Chegirma", "Toʻlangan"),
            listOf("Shifokor", "Xizmatlar", "Toʻlangan", "Qoida", "Haq"),
            listOf("Agent", "Toʻlangan tashriflar", "Toʻlanishi kerak"),
            mapOf(PayKind.PERCENT to "%", PayKind.FIXED to "har xizmat uchun"),
        ),
        "uz-Cyrl" to Texts(
            listOf("Жами", "Кунлар", "Хизматлар", "Шифокорлар", "Агентлар"),
            listOf("Кўрсаткич", "Қиймат"),
            listOf("Тўловлар сони", "Нақд", "Карта", "Ўтказма", "Жами тушум", "Нарх бўйича", "Чегирмалар", "Қайтаришлар", "Чиқимлар", "Соф", "Янги беморлар", "Ташрифлар", "Беморлар"),
            listOf("Сана", "Нақд", "Карта", "Ўтказма", "Жами", "Қайтаришлар", "Чиқимлар"),
            listOf("Хизмат", "Гуруҳ", "Сони", "Нарх бўйича", "Чегирма", "Тўланган"),
            listOf("Шифокор", "Хизматлар", "Тўланган", "Қоида", "Ҳақ"),
            listOf("Агент", "Тўланган ташрифлар", "Тўланиши керак"),
            mapOf(PayKind.PERCENT to "%", PayKind.FIXED to "ҳар хизмат учун"),
        ),
        "ru" to Texts(
            listOf("Итого", "Дни", "Услуги", "Врачи", "Агенты"),
            listOf("Показатель", "Значение"),
            listOf("Число оплат", "Наличные", "Карта", "Перечисление", "Всего поступлений", "По прайсу", "Скидки", "Возвраты", "Расходы", "Чистыми", "Новые пациенты", "Визиты", "Пациенты"),
            listOf("Дата", "Наличные", "Карта", "Перечисление", "Всего", "Возвраты", "Расходы"),
            listOf("Услуга", "Группа", "Кол-во", "По прайсу", "Скидка", "Оплачено"),
            listOf("Врач", "Услуг", "Оплачено", "Правило", "К выплате"),
            listOf("Агент", "Оплаченные визиты", "К выплате"),
            mapOf(PayKind.PERCENT to "%", PayKind.FIXED to "за услугу"),
        ),
    )

    private data class Texts(
        val sheets: List<String>,
        val summaryHead: List<String>,
        val summaryRows: List<String>,
        val days: List<String>,
        val services: List<String>,
        val doctors: List<String>,
        val agents: List<String>,
        val kinds: Map<PayKind, String>,
    )

    fun build(r: FullReport, lang: String): ByteArray {
        val tx = texts[lang] ?: texts.getValue("uz-Latn")
        return XSSFWorkbook().use { wb ->
            val t = r.summary.totals
            sheet(wb.createSheet(tx.sheets[0]), tx.summaryHead, tx.summaryRows.zip(
                listOf(t.payments.toLong(), t.cash, t.card, t.transfer, t.income, t.gross, t.discount, t.refunds, t.expenses, t.net,
                    r.summary.newPatients.toLong(), r.summary.visits.toLong(), r.summary.patients.toLong()),
            ).map { (k, v) -> listOf(k, v) })
            sheet(wb.createSheet(tx.sheets[1]), tx.days, r.days.map { listOf(it.day.toString(), it.cash, it.card, it.transfer, it.income, it.refunds, it.expenses) })
            sheet(wb.createSheet(tx.sheets[2]), tx.services, r.services.map { listOf(it.serviceName, it.groupName ?: "", it.count.toLong(), it.gross, it.discount, it.net) })
            sheet(wb.createSheet(tx.sheets[3]), tx.doctors, r.doctors.map { d ->
                val rule = d.rule?.let { if (it.kind == PayKind.PERCENT) "${it.value} ${tx.kinds.getValue(PayKind.PERCENT)}" else "${it.value} ${tx.kinds.getValue(PayKind.FIXED)}" } ?: "—"
                listOf(d.doctorName, d.services.toLong(), d.net, rule, d.earnings)
            })
            sheet(wb.createSheet(tx.sheets[4]), tx.agents, r.agents.map { listOf(it.agentName, it.paidVisits.toLong(), it.owed) })
            ByteArrayOutputStream().also(wb::write).toByteArray()
        }
    }

    private fun sheet(sheet: Sheet, header: List<String>, rows: List<List<Any>>) {
        val bold = sheet.workbook.createCellStyle().apply { setFont(sheet.workbook.createFont().apply { bold = true }) }
        sheet.createRow(0).also { row -> header.forEachIndexed { i, h -> row.createCell(i).apply { setCellValue(h); cellStyle = bold } } }
        rows.forEachIndexed { r, values ->
            val row = sheet.createRow(r + 1)
            values.forEachIndexed { i, v ->
                val cell = row.createCell(i)
                when (v) {
                    is Long -> cell.setCellValue(v.toDouble())
                    else -> cell.setCellValue(v.toString())
                }
            }
        }
        header.indices.forEach { sheet.setColumnWidth(it, if (it == 0) 9000 else 4200) }
        sheet.createFreezePane(0, 1)
    }
}
