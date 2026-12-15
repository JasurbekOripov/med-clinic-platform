package uz.medclinic.vendor.clinicaccess.api

import uz.medclinic.vendor.devices.api.AuthenticatedDevice
import uz.medclinic.vendorprotocol.CommandResult
import uz.medclinic.vendorprotocol.SignedCommand

/** Used by the heartbeat: hands signed commands to a Clinic Server and takes back what it did with them. */
interface CommandDelivery {
    /** Open, unexpired commands of the device's clinic that this device has not reported on yet. */
    fun commandsFor(device: AuthenticatedDevice): List<SignedCommand>

    /** Idempotent; results for unknown commands or other clinics are ignored. Runs in the caller's transaction. */
    fun recordResults(device: AuthenticatedDevice, results: List<CommandResult>)
}
