package uz.medclinic.vendor.licensing.application

import org.springframework.stereotype.Service
import uz.medclinic.license.SignedVendorCommand
import uz.medclinic.license.VendorCommandPayload
import uz.medclinic.license.VendorCommandSigner
import uz.medclinic.vendor.licensing.api.CommandSigning
import uz.medclinic.vendor.licensing.infrastructure.SigningKeys

@Service
class CommandSigningService(keys: SigningKeys) : CommandSigning {
    private val signer = VendorCommandSigner(keys.keyId, keys.privateKey)

    override fun sign(payload: VendorCommandPayload): SignedVendorCommand = signer.sign(payload)
}
