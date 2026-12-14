import { Printer } from "lucide-react";
import { useTranslation } from "react-i18next";
import { Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { usePatient, usePrintSettings, useVisitSlips } from "@/api/hooks";
import type { Visit } from "@/api/types";
import { printDocument } from "@/features/print/print";
import { PrintPortal } from "@/features/print/PrintPortal";
import { VisitCheck } from "@/features/print/VisitCheck";

/** The registration check: opens after services are ordered (Enter prints) and from the visit card. */
export function VisitCheckDialog({ visit, onClose }: { visit: Visit; onClose: () => void }) {
  const { t } = useTranslation();
  const clinic = usePrintSettings();
  const patient = usePatient(visit.patientId);
  const slips = useVisitSlips(visit.id);
  const ready = !clinic.isPending && !slips.isPending;
  const check = <VisitCheck visit={visit} patient={patient.data} slips={slips.data ?? []} clinic={clinic.data} />;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("visits.checkTitle", { no: visit.visitNo })}</DialogTitle>
        <div className="mt-4 max-h-[55vh] overflow-y-auto rounded-lg border border-border bg-white p-4">
          {ready ? check : <Spinner />}
        </div>
        <DialogFooter>
          <Button type="button" variant="ghost" onClick={onClose}>{t("common.close")}</Button>
          <Button type="button" size="lg" autoFocus disabled={!ready} onClick={() => printDocument("receipt80")}>
            <Printer /> {t("common.print")}
          </Button>
        </DialogFooter>
        {ready && <PrintPortal>{check}</PrintPortal>}
      </DialogContent>
    </Dialog>
  );
}
