import { Check, Tag, Undo2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { errorMessage } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useCollection, useCollectionActions } from "@/api/hooks";
import type { CollectionTube, CollectionVisit } from "@/api/types";
import { ageOn } from "@/features/patients/age";
import { LabelsDialog } from "./LabelsDialog";
import { TubeDot } from "./TubeChip";

/**
 * The collection point: each paid patient with the tubes to fill (tests grouped by tube, so blood is taken once).
 * "Olindi" marks every test in the tube and opens its labels (barcode per section and tube); a mistake can be undone
 * until the lab starts on it.
 */
export function Collection() {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useCollection();
  const waiting = (data ?? []).filter((v) => v.tubes.some((x) => !x.collected));
  const done = (data ?? []).filter((v) => v.tubes.every((x) => x.collected));
  // Held here, not in the card: a visit whose last tube is taken moves to "collected today" (a new card), and its
  // labels must still open.
  const [labelsFor, setLabelsFor] = React.useState<string[] | null>(null);
  return (
    <>
      <PageHeader title={t("lab.collection")} subtitle={t("lab.collectionSubtitle")} />
      {isPending ? (
        <Spinner />
      ) : error ? (
        <ErrorState error={error} onRetry={() => void refetch()} />
      ) : data.length === 0 ? (
        <Card><EmptyState text={t("lab.nothingToCollect")} /></Card>
      ) : (
        <div className="space-y-6">
          {waiting.length > 0 && <Group title={t("lab.toCollect", { count: waiting.length })} visits={waiting} onLabels={setLabelsFor} />}
          {done.length > 0 && <Group title={t("lab.collectedToday", { count: done.length })} visits={done} onLabels={setLabelsFor} />}
        </div>
      )}
      {labelsFor && <LabelsDialog resultIds={labelsFor} onClose={() => setLabelsFor(null)} />}
    </>
  );
}

type OnLabels = (resultIds: string[]) => void;

function Group({ title, visits, onLabels }: { title: string; visits: CollectionVisit[]; onLabels: OnLabels }) {
  return (
    <section>
      <h2 className="mb-2 text-sm font-semibold uppercase tracking-wide text-muted-foreground">{title}</h2>
      <div className="grid gap-4 lg:grid-cols-2">
        {visits.map((v) => <VisitCard key={v.visitId} visit={v} onLabels={onLabels} />)}
      </div>
    </section>
  );
}

function VisitCard({ visit, onLabels }: { visit: CollectionVisit; onLabels: OnLabels }) {
  const { t } = useTranslation();
  const { collect } = useCollectionActions();
  const p = visit.patient;
  const open = visit.tubes.filter((x) => !x.collected);
  const fail = (e: unknown) => toast.error(errorMessage(t, e));
  return (
    <Card className="p-4">
      <div className="mb-3 flex items-start justify-between gap-3">
        <div className="min-w-0">
          <div className="truncate font-semibold">{p?.fullName ?? "—"}</div>
          <div className="text-sm text-muted-foreground">
            {p ? `${t("patients.card")} ${p.cardNo} · ${t("patients.age", { count: ageOn(p.birthDate) })} · ${t(`gender.${p.gender}`)} · ` : ""}
            {formatDateTime(visit.since)}
          </div>
        </div>
        {open.length > 1 && (
          <Button size="sm" disabled={collect.isPending} onClick={() => {
            const ids = open.flatMap((x) => x.resultIds);
            // mutateAsync, not mutate callbacks: this card may unmount (moves to "collected today") before they run.
            void collect.mutateAsync(ids).then(() => onLabels(ids), fail);
          }}>
            <Check /> {t("lab.collectAll", { count: open.length })}
          </Button>
        )}
      </div>
      <ul className="divide-y divide-border rounded-lg border border-border">
        {visit.tubes.map((x) => <TubeRow key={x.resultIds.join()} tube={x} onLabels={onLabels} />)}
      </ul>
    </Card>
  );
}

function TubeRow({ tube, onLabels }: { tube: CollectionTube; onLabels: OnLabels }) {
  const { t } = useTranslation();
  const { collect, undo } = useCollectionActions();
  const fail = (e: unknown) => toast.error(errorMessage(t, e));
  return (
    <li className={cn("flex flex-wrap items-center gap-x-3 gap-y-1 px-3 py-2.5", tube.collected && "bg-muted/40")}>
      <TubeDot color={tube.color} className="size-4" />
      <div className="min-w-40 flex-1">
        <div className="font-medium">{tube.tubeName ?? t("lab.noTube")}</div>
        <div className="text-sm text-muted-foreground">{tube.services.join(", ")}</div>
        {tube.retakeReason && !tube.collected && (
          <div className="text-sm font-medium text-red-700">{t("lab.retakeNeeded", { reason: tube.retakeReason })}</div>
        )}
      </div>
      {tube.collected ? (
        <div className="ml-auto flex items-center gap-2 text-sm text-emerald-700 dark:text-emerald-400">
          <Check className="size-4" aria-hidden />
          <span>{tube.collectedAt ? formatDateTime(tube.collectedAt) : ""}{tube.collectedByName ? ` · ${tube.collectedByName}` : ""}</span>
          <Button size="icon" variant="ghost" aria-label={t("lab.printLabels")} title={t("lab.printLabels")} onClick={() => onLabels(tube.resultIds)}>
            <Tag />
          </Button>
          {tube.canUndo && (
            <Button size="icon" variant="ghost" aria-label={t("lab.undoCollect")} title={t("lab.undoCollect")} disabled={undo.isPending}
              onClick={() => undo.mutate(tube.resultIds, { onError: fail })}>
              <Undo2 />
            </Button>
          )}
        </div>
      ) : (
        <Button size="sm" variant="secondary" className="ml-auto" disabled={collect.isPending}
          onClick={() => void collect.mutateAsync(tube.resultIds).then(() => onLabels(tube.resultIds), fail)}>
          {t("lab.collected")}
        </Button>
      )}
    </li>
  );
}
