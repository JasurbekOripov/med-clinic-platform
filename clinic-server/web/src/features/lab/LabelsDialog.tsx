import { Printer } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { ErrorState, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { useCollectionActions } from "@/api/hooks";
import { printDocument } from "@/features/print/print";
import { PrintPortal } from "@/features/print/PrintPortal";
import { labelKey, TubeLabel, TubeLabels } from "@/features/print/TubeLabel";

/**
 * Tube labels for the tubes just taken (or a reprint): one number per tube and a label per section on it, with a barcode the lab scans.
 * Opens after "Olindi"; Enter prints. The numbers are given on the first print and stay the same on a reprint.
 */
export function LabelsDialog({ resultIds, onClose }: { resultIds: string[]; onClose: () => void }) {
  const { t } = useTranslation();
  const { labels } = useCollectionActions();
  const { mutate } = labels;
  const key = resultIds.join();
  React.useEffect(() => {
    mutate(key.split(","));
  }, [key, mutate]);
  const data = labels.data;
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("lab.labelsTitle", { count: data?.length ?? 0 })}</DialogTitle>
        <div className="mt-4 flex max-h-[55vh] flex-wrap justify-center gap-3 overflow-y-auto rounded-lg border border-border bg-muted/40 p-4">
          {labels.isError ? (
            <ErrorState error={labels.error} onRetry={() => mutate(key.split(","))} />
          ) : !data ? (
            <Spinner />
          ) : (
            data.map((l) => <div key={labelKey(l)} className="shadow-sm ring-1 ring-border"><TubeLabel label={l} /></div>)
          )}
        </div>
        <p className="mt-2 text-xs text-muted-foreground">{t("lab.labelsHint")}</p>
        <DialogFooter>
          <Button type="button" variant="ghost" onClick={onClose}>{t("common.close")}</Button>
          <Button type="button" size="lg" autoFocus disabled={!data?.length} onClick={() => printDocument("label")}>
            <Printer /> {t("common.print")}
          </Button>
        </DialogFooter>
        {data && data.length > 0 && <PrintPortal><TubeLabels labels={data} /></PrintPortal>}
      </DialogContent>
    </Dialog>
  );
}
