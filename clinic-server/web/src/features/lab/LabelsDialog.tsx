import { Printer } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { ErrorState, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { useCollectionActions } from "@/api/hooks";
import { printDocument } from "@/features/print/print";
import { PrintPortal } from "@/features/print/PrintPortal";
import {
  labelKey,
  labelPaper,
  type LabelOrientation,
  OrientedTubeLabel,
  saveLabelOrientation,
  savedLabelOrientation,
  TubeLabels,
} from "@/features/print/TubeLabel";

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
  const [orientation, setOrientation] = React.useState<LabelOrientation>(savedLabelOrientation);
  const choose = (o: LabelOrientation) => {
    setOrientation(o);
    saveLabelOrientation(o);
  };
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("lab.labelsTitle", { count: data?.length ?? 0 })}</DialogTitle>
        <div className="mt-3 flex items-center gap-2 text-sm" role="radiogroup" aria-label={t("lab.labelOrientation")}>
          <span className="text-muted-foreground">{t("lab.labelOrientation")}:</span>
          {(["landscape", "portrait"] as const).map((o) => (
            <Button key={o} type="button" size="sm" role="radio" aria-checked={orientation === o} variant={orientation === o ? "primary" : "secondary"} onClick={() => choose(o)}>
              {t(`lab.labelOrientation_${o}`)}
            </Button>
          ))}
        </div>
        <div className="mt-4 flex max-h-[55vh] flex-wrap justify-center gap-3 overflow-y-auto rounded-lg border border-border bg-muted/40 p-4">
          {labels.isError ? (
            <ErrorState error={labels.error} onRetry={() => mutate(key.split(","))} />
          ) : !data ? (
            <Spinner />
          ) : (
            data.map((l) => <div key={labelKey(l)} className="shadow-sm ring-1 ring-border"><OrientedTubeLabel label={l} orientation={orientation} /></div>)
          )}
        </div>
        <p className="mt-2 text-xs text-muted-foreground">{t("lab.labelsHint")}</p>
        <DialogFooter>
          <Button type="button" variant="ghost" onClick={onClose}>{t("common.close")}</Button>
          <Button type="button" size="lg" autoFocus disabled={!data?.length} onClick={() => printDocument(labelPaper(orientation))}>
            <Printer /> {t("common.print")}
          </Button>
        </DialogFooter>
        {data && data.length > 0 && <PrintPortal><TubeLabels labels={data} orientation={orientation} /></PrintPortal>}
      </DialogContent>
    </Dialog>
  );
}
