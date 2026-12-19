package uz.medclinic.clinic.catalog.api

import java.util.UUID

/**
 * The wards' bed-day prices (owner's decision, 2026-12-19: "in statsionar I set one price in its settings, don't add
 * services there"). A ward bills its bed-days through a service of its own that the server keeps in a hidden group:
 * the price list and Reception never show it, while payments, receipts and refunds work as for every other service.
 * Every change is audited like an Admin's price change.
 */
interface WardPriceList {
    /**
     * The bed-day service of the ward named [wardName] at [price] UZS per day: moves [serviceId] (the ward's current
     * one, null for a new ward) into the hidden group and renames and reprices it, or makes a new one when there is
     * none or [shared] (another ward bills the same service). Returns its id.
     */
    fun saveBedDay(serviceId: UUID?, shared: Boolean, wardName: String, price: Long): UUID

    /** Price per day of each of [serviceIds] that still exists. */
    fun prices(serviceIds: Set<UUID>): Map<UUID, Long>
}
