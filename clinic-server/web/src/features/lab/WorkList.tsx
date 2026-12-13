import { Ban, CheckCircle2, CircleDashed, PencilLine, ScanBarcode } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { EmptyState, ErrorState, Segmented, Spinner } from "@medclinic/web-ui/components/Common";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { safeStorage as storage } from "@medclinic/web-ui/lib/storage";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useLabHistory, useLabWork } from "@/api/hooks";
import type { LabWorkItem } from "@/api/types";
import { matchesStage, STAGE_FILTERS, type StageFilter } from "./workStage";

const LAST_SECTION = "clinic.lab.section";
const ALL = "all";
const NONE = "none";

const ICON = { WAITING: CircleDashed, DRAFT: PencilLine, READY: CheckCircle2, CANCELLED: Ban } as const;
const TONE = { WAITING: "gray", DRAFT: "amber", READY: "green", CANCELLED: "red" } as const;

/** Paid (or Admin-allowed) tests: still to do first (any day), then today's finished ones. Refreshes by itself. */
export function WorkList({ onOpen }: { onOpen: (id: string) => void }) {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useLabWork();
  // Each lab PC remembers its section (the IFA room keeps seeing IFA work).
  const [section, setSection] = React.useState<string>(() => storage.get(LAST_SECTION) ?? ALL);
  // Who still has to give a sample, who gave it, whose results are ready.
  const [stage, setStage] = React.useState<StageFilter>("ALL");
  if (isPending) return <Spinner />;
  if (error) return <ErrorState error={error} onRetry={() => void refetch()} />;
  if (data.length === 0) return <Card><EmptyState text={t("lab.noWork")} /></Card>;

  const options = new Map<string, string>();
  for (const w of data) options.set(w.sectionId ?? NONE, w.sectionName ?? t("lab.noSection"));
  const chosen = section === ALL || options.has(section) ? section : ALL;
  const inSection = chosen === ALL ? data : data.filter((w) => (w.sectionId ?? NONE) === chosen);
  const visible = inSection.filter((w) => matchesStage(w, stage));
  const open = visible.filter((w) => w.status === "WAITING" || w.status === "DRAFT");
  const done = visible.filter((w) => w.status === "READY");
  const cancelled = visible.filter((w) => w.status === "CANCELLED");
  const choose = (v: string) => {
    setSection(v);
    storage.set(LAST_SECTION, v);
  };
  return (
    <div className="space-y-5">
      <ScanBox onOpen={onOpen} />
      {(options.size > 1 || !options.has(NONE)) && (
        <Segmented
          value={chosen}
          onChange={choose}
          options={[
            { value: ALL, label: t("lab.allSections") },
            ...[...options].sort((a, b) => (a[0] === NONE ? 1 : b[0] === NONE ? -1 : a[1].localeCompare(b[1]))).map(([value, label]) => ({ value, label })),
          ]}
        />
      )}
      <Segmented
        value={stage}
        onChange={setStage}
        options={STAGE_FILTERS.map((s) => ({ value: s, label: t(`lab.stage.${s}`), count: inSection.filter((w) => matchesStage(w, s)).length }))}
      />
      {visible.length === 0 && <Card><EmptyState text={t("lab.stageEmpty")} /></Card>}
      <WorkSection title={t("lab.toDo", { count: open.length })} items={open} onOpen={onOpen} />
      {done.length > 0 && <WorkSection title={t("lab.doneToday", { count: done.length })} items={done} onOpen={onOpen} />}
      {cancelled.length > 0 && <WorkSection title={t("lab.cancelledToday", { count: cancelled.length })} items={cancelled} onOpen={onOpen} />}
    </div>
  );
}

/** Digits only: what a barcode scanner types from a tube label (it ends with Enter). */
const SAMPLE_NO = /^\d{1,12}$/;

/**
 * Scan a tube label (or type its number) and press Enter: one analysis opens at once; a tube shared by several forms
 * of a section lists them. Works for any day, not only today's work.
 */
function ScanBox({ onOpen }: { onOpen: (id: string) => void }) {
  const { t } = useTranslation();
  const [text, setText] = React.useState("");
  const [sampleNo, setSampleNo] = React.useState<number | null>(null);
  const found = useLabHistory({ sampleNo: sampleNo ?? undefined }, sampleNo !== null);
  React.useEffect(() => {
    if (found.data?.length === 1 && !found.isPlaceholderData) {
      setSampleNo(null);
      setText("");
      onOpen(found.data[0]!.id);
    }
  }, [found.data, found.isPlaceholderData, onOpen]);
  const submit = () => {
    const value = text.trim();
    if (SAMPLE_NO.test(value)) setSampleNo(Number(value));
  };
  return (
    <div className="space-y-3">
      <div className="relative max-w-md">
        <ScanBarcode className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
        <Input
          type="search"
          inputMode="numeric"
          aria-label={t("lab.scanLabel")}
          placeholder={t("lab.scanLabel")}
          value={text}
          onChange={(e) => {
            setText(e.target.value);
            if (!e.target.value) setSampleNo(null);
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter") {
              e.preventDefault();
              submit();
            }
          }}
          className="pl-9"
        />
      </div>
      {sampleNo !== null && found.isFetching && <Spinner />}
      {sampleNo !== null && found.error && <ErrorState error={found.error} onRetry={() => void found.refetch()} />}
      {sampleNo !== null && found.data && !found.isFetching && found.data.length === 0 && (
        <p className="text-sm font-medium text-danger">{t("lab.scanNotFound", { no: sampleNo })}</p>
      )}
      {sampleNo !== null && found.data && found.data.length > 1 && (
        <WorkSection title={t("lab.scanFound", { no: sampleNo })} items={found.data} onOpen={onOpen} />
      )}
    </div>
  );
}

export function WorkSection({ title, items, onOpen }: { title: string; items: LabWorkItem[]; onOpen: (id: string) => void }) {
  const { t } = useTranslation();
  if (items.length === 0) return null;
  return (
    <Card className="overflow-hidden">
      <div className="border-b border-border bg-muted/40 px-5 py-2.5 text-sm font-semibold">{title}</div>
      <ul className="divide-y divide-border">
        {items.map((w) => {
          const Icon = ICON[w.status];
          return (
            <li key={w.id}>
              <button type="button" onClick={() => onOpen(w.id)} className={cn("flex w-full items-center gap-4 px-5 py-3 text-left hover:bg-muted", (w.status === "READY" || w.status === "CANCELLED") && "opacity-70")}>
                <Icon className={cn("size-5 shrink-0", w.status === "READY" ? "text-emerald-600" : w.status === "CANCELLED" ? "text-red-600" : w.status === "DRAFT" ? "text-amber-600" : "text-muted-foreground")} aria-hidden />
                <div className="min-w-0 flex-1">
                  <div className="truncate font-medium">{w.patient?.fullName ?? "—"}</div>
                  <div className="truncate text-sm text-muted-foreground">
                    {w.serviceName} · {t("patients.card")} {w.patient?.cardNo} · {formatDateTime(w.createdAt)}
                    {w.sampleNo != null && ` · ${t("lab.sampleNo", { no: w.sampleNo })}`}
                  </div>
                  {w.status === "CANCELLED" && w.cancelReason && <div className="truncate text-sm text-red-700">{t("lab.reasonLabel")}: {w.cancelReason}</div>}
                </div>
                {/* Not blocking: the lab may take the sample itself, entering values marks it taken. */}
                {w.retakeReason && w.status === "WAITING" && <Badge tone="red" title={w.retakeReason}>{t("lab.retakeBadge")}</Badge>}
                {!w.collectedAt && w.status === "WAITING" && <Badge tone="amber">{t("lab.notCollected")}</Badge>}
                <Badge tone={TONE[w.status]}>{t(`lab.status.${w.status}`)}</Badge>
              </button>
            </li>
          );
        })}
      </ul>
    </Card>
  );
}
