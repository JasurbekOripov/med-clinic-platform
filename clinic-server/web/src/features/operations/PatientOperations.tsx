import { Scissors } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { formatDate } from "@medclinic/web-ui/lib/format";
import { usePatientOperations } from "@/api/hooks";
import { usePermissions } from "@/features/auth/permissions";
import { OperationDetail, STATUS_TONE } from "./OperationDetail";
import { dayOf, timeOf } from "./time";

/** A patient's operations on their page (for those who may see operations). */
export function PatientOperations({ patientId }: { patientId: string }) {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const allowed = can("OPERATIONS_WORK") || can("VISIT_CREATE") || can("SETTINGS_MANAGE");
  const { data } = usePatientOperations(patientId, allowed);
  const [openId, setOpenId] = React.useState<string | null>(null);
  if (!allowed || !data || data.length === 0) return null;
  const open = data.find((o) => o.id === openId) ?? null;
  return (
    <section className="mt-8">
      <h2 className="mb-3 flex items-center gap-2 text-lg font-semibold"><Scissors className="size-5 text-primary" aria-hidden /> {t("operations.title")}</h2>
      <Card className="divide-y divide-border">
        {data.map((o) => (
          <button key={o.id} type="button" onClick={() => setOpenId(o.id)} className="flex w-full items-center gap-4 px-5 py-3 text-left hover:bg-muted">
            <span className="w-36 shrink-0 text-sm tabular-nums text-muted-foreground">{formatDate(dayOf(o.plannedAt))} {timeOf(o.plannedAt)}</span>
            <span className="min-w-0 flex-1 truncate font-medium">{o.procedure}</span>
            <span className="hidden truncate text-sm text-muted-foreground sm:block">{o.surgeonName}</span>
            <Badge tone={STATUS_TONE[o.status]}>{t(`operations.status.${o.status}`)}</Badge>
          </button>
        ))}
      </Card>
      {open && <OperationDetail operation={open} onClose={() => setOpenId(null)} />}
    </section>
  );
}
