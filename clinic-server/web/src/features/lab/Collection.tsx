import { Check, Undo2 } from "lucide-react";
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
import { TubeDot } from "./TubeChip";

/**
 * The collection point: each paid patient with the tubes to fill (tests grouped by tube, so blood is taken once).
 * "Olindi" marks every test in the tube; a mistake can be undone until the lab starts on it.
 */
export function Collection() {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useCollection();
  const waiting = (data ?? []).filter((v) => v.tubes.some((x) => !x.collected));
  const done = (data ?? []).filter((v) => v.tubes.every((x) => x.collected));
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
          {waiting.length > 0 && <Group title={t("lab.toCollect", { count: waiting.length })} visits={waiting} />}
          {done.length > 0 && <Group title={t("lab.collectedToday", { count: done.length })} visits={done} />}
        </div>
      )}
    </>
  );
}

function Group({ title, visits }: { title: string; visits: CollectionVisit[] }) {
  return (
    <section>
      <h2 className="mb-2 text-sm font-semibold uppercase tracking-wide text-muted-foreground">{title}</h2>
      <div className="grid gap-4 lg:grid-cols-2">
        {visits.map((v) => <VisitCard key={v.visitId} visit={v} />)}
      </div>
    </section>
  );
}

function VisitCard({ visit }: { visit: CollectionVisit }) {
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
          <Button size="sm" disabled={collect.isPending} onClick={() => collect.mutate(open.flatMap((x) => x.resultIds), { onError: fail })}>
            <Check /> {t("lab.collectAll", { count: open.length })}
          </Button>
        )}
      </div>
      <ul className="divide-y divide-border rounded-lg border border-border">
        {visit.tubes.map((x) => <TubeRow key={x.resultIds.join()} tube={x} />)}
      </ul>
    </Card>
  );
}

function TubeRow({ tube }: { tube: CollectionTube }) {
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
          {tube.canUndo && (
            <Button size="icon" variant="ghost" aria-label={t("lab.undoCollect")} title={t("lab.undoCollect")} disabled={undo.isPending}
              onClick={() => undo.mutate(tube.resultIds, { onError: fail })}>
              <Undo2 />
            </Button>
          )}
        </div>
      ) : (
        <Button size="sm" variant="secondary" className="ml-auto" disabled={collect.isPending} onClick={() => collect.mutate(tube.resultIds, { onError: fail })}>
          {t("lab.collected")}
        </Button>
      )}
    </li>
  );
}
