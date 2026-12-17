package uz.medclinic.clinic.catalog.api

import java.util.UUID

/** A service of the price list as the lab sees it: a test it sells from one of its categories. */
data class LabServiceInfo(val id: UUID, val groupId: UUID, val name: String, val price: Long, val active: Boolean)

/**
 * The part of the price list the lab manages itself (owner's decision, 2026-12-12): one category per lab section and
 * the services filled in with its forms. Every change is audited like an Admin's price change.
 */
interface LabPriceList {
    /**
     * The category (price-list group) of a lab section named [name]: renames [groupId] when it still exists, otherwise
     * reuses a group with that name or creates one. Returns the group id.
     */
    fun category(groupId: UUID?, name: String): UUID

    /**
     * Creates a lab test's service ([serviceId] null; an existing service of the same name in the category is reused)
     * or moves it to [groupId] and sets its name, price and [active] (on sale while its form is active). Returns its id.
     */
    fun saveService(serviceId: UUID?, groupId: UUID, name: String, price: Long, active: Boolean): UUID

    /**
     * The service a new form is sold as: the one named [name] in [groupId], left exactly as it is (the Admin may have
     * priced it already), or a new one with price 0, off sale until someone prices it. Returns its id.
     */
    fun unpricedService(groupId: UUID, name: String): UUID

    /** Takes a service off sale: no form fills it any more, so Reception must not sell it. */
    fun deactivate(serviceId: UUID)

    /**
     * No form fills the service any more: one nobody priced (price 0) leaves the price list (soft delete; past visits
     * keep their own copy), a priced one only goes off sale, as with [deactivate].
     */
    fun retire(serviceId: UUID)

    fun find(ids: Set<UUID>): List<LabServiceInfo>
}
