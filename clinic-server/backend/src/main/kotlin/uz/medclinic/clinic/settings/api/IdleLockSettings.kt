package uz.medclinic.clinic.settings.api

/** The clinic's idle screen-lock minutes, read on every request by the server-side lock (cached briefly). */
interface IdleLockSettings {
    fun idleLockMinutes(): Int
}
