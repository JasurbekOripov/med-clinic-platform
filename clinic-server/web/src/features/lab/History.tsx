import { ChevronLeft, ChevronRight } from "lucide-react";
import { useTranslation } from "react-i18next";
import { EmptyState, ErrorState, Segmented, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { formatDate, todayInTashkent } from "@medclinic/web-ui/lib/format";
import { useLabHistory } from "@/api/hooks";
import { addDays } from "@/features/operations/time";
import { type PickedPatient, PatientPicker } from "@/features/patients/PatientPicker";
import { WorkSection } from "./WorkList";

/** Kept by the lab page, so coming back from a result shows the same day or patient. */
export type HistoryFilter = { by: "day"; day: string } | { by: "patient"; patient: PickedPatient | null };

export const initialHistory = (): HistoryFilter => ({ by: "day", day: todayInTashkent() });

/** The lab's history: a result from months ago, found by the day it arrived or by the patient. */
export function History({ filter, onChange, onOpen }: { filter: HistoryFilter; onChange: (f: HistoryFilter) => void; onOpen: (id: string) => void }) {
  const { t } = useTranslation();
  const today = todayInTashkent();
  return (
    <div className="space-y-5">
      <Segmented
        value={filter.by}
        onChange={(by) => onChange(by === "day" ? initialHistory() : { by: "patient", patient: null })}
        options={[
          { value: "day" as const, label: t("lab.historyByDay") },
          { value: "patient" as const, label: t("lab.historyByPatient") },
        ]}
      />
      {filter.by === "day" ? (
        <div className="flex flex-wrap items-center gap-2">
          <Button size="icon" variant="secondary" aria-label={t("lab.prevDay")} onClick={() => onChange({ by: "day", day: addDays(filter.day, -1) })}><ChevronLeft /></Button>
          {/* Empty means the user cleared the field: keep the last day instead of asking the server for "today". */}
          <Input type="date" aria-label={t("lab.historyDate")} value={filter.day} max={today} onChange={(e) => e.target.value && onChange({ by: "day", day: e.target.value })} className="h-9 w-44" />
          <Button size="icon" variant="secondary" aria-label={t("lab.nextDay")} disabled={filter.day >= today} onClick={() => onChange({ by: "day", day: addDays(filter.day, 1) })}><ChevronRight /></Button>
          {filter.day !== today && <Button size="sm" variant="ghost" onClick={() => onChange({ by: "day", day: today })}>{t("reports.preset.today")}</Button>}
          <span className="ml-2 text-sm text-muted-foreground">{formatDate(filter.day)}</span>
        </div>
      ) : (
        <div className="max-w-md"><PatientPicker value={filter.patient} onChange={(patient) => onChange({ by: "patient", patient })} /></div>
      )}
      {filter.by === "day" ? <Results date={filter.day} onOpen={onOpen} /> : filter.patient ? <Results patientId={filter.patient.id} onOpen={onOpen} /> : null}
    </div>
  );
}

function Results({ date, patientId, onOpen }: { date?: string; patientId?: string; onOpen: (id: string) => void }) {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useLabHistory({ date, patientId });
  if (isPending) return <Spinner />;
  if (error) return <ErrorState error={error} onRetry={() => void refetch()} />;
  if (data.length === 0) return <Card><EmptyState text={t("lab.historyEmpty")} /></Card>;
  return <WorkSection title={t("lab.historyCount", { count: data.length })} items={data} onOpen={onOpen} />;
}
