import { Ban, CheckCircle2, Pencil, Printer } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { FormError } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, Textarea } from "@medclinic/web-ui/components/ui/input";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDate } from "@medclinic/web-ui/lib/format";
import { useOperationActions, usePrintSettings } from "@/api/hooks";
import type { Operation } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";
import { ageOn } from "@/features/patients/age";
import { OperationProtocolDocument } from "@/features/print/OperationProtocolDocument";
import { printDocument } from "@/features/print/print";
import { PrintPortal } from "@/features/print/PrintPortal";
import { ReasonDialog } from "@/features/visits/ReasonDialog";
import { OperationForm } from "./OperationForm";
import { dayOf, endOf, timeOf, toInstant } from "./time";

export const STATUS_TONE = { PLANNED: "blue", DONE: "green", CANCELLED: "gray" } as const;

/** One operation: details, and the actions its status and the user's permissions allow. */
export function OperationDetail({ operation: o, onClose }: { operation: Operation; onClose: () => void }) {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const mayPlan = can("OPERATIONS_WORK") || can("VISIT_CREATE");
  const clinic = usePrintSettings();
  const { cancel } = useOperationActions();
  const [mode, setMode] = React.useState<"view" | "edit" | "done" | "protocol" | "cancel">("view");
  const [printing, setPrinting] = React.useState(false);

  React.useEffect(() => {
    if (!printing) return;
    const done = () => setPrinting(false);
    window.addEventListener("afterprint", done, { once: true });
    const frame = requestAnimationFrame(() => printDocument("a4"));
    return () => { cancelAnimationFrame(frame); window.removeEventListener("afterprint", done); };
  }, [printing]);

  if (mode === "edit") return <OperationForm operation={o} day={dayOf(o.plannedAt)} onClose={() => setMode("view")} />;
  if (mode === "done" || mode === "protocol") return <ProtocolDialog operation={o} closing={mode === "done"} onClose={() => setMode("view")} />;
  if (mode === "cancel") {
    return (
      <ReasonDialog
        title={t("operations.cancelTitle")}
        confirmLabel={t("operations.cancel")}
        danger
        onClose={() => setMode("view")}
        onConfirm={(reason) => cancel.mutateAsync({ id: o.id, reason, version: o.version }).then(() => { toast.success(t("common.saved")); onClose(); })}
      />
    );
  }

  const planned = o.status === "PLANNED";
  const facts: [string, React.ReactNode][] = [
    [t("operations.patient"), o.patient ? `${o.patient.fullName} · ${t("patients.age", { count: ageOn(o.patient.birthDate) })} · ${t(`gender.${o.patient.gender}`)}` : "—"],
    [t("operations.when"), `${formatDate(dayOf(o.plannedAt))} ${timeOf(o.plannedAt)}–${timeOf(endOf(o.plannedAt, o.durationMin))}`],
    [t("operations.room"), o.roomName ?? "—"],
    [t("operations.surgeon"), o.surgeonName],
    [t("operations.assistants"), o.assistants ?? "—"],
    [t("operations.anesthesiologist"), o.anesthesiologistName ?? "—"],
    [t("operations.anesthesia"), t(`operations.anesthesiaKind.${o.anesthesia}`)],
    ...(o.note ? [[t("operations.note"), o.note] as [string, React.ReactNode]] : []),
    ...(o.startedAt && o.endedAt ? [[t("operations.actual"), `${timeOf(o.startedAt)}–${timeOf(o.endedAt)}`] as [string, React.ReactNode]] : []),
    ...(o.cancelReason ? [[t("operations.cancelReason"), o.cancelReason] as [string, React.ReactNode]] : []),
  ];

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent wide className="max-w-3xl">
        <div className="flex items-start justify-between gap-3 pr-8">
          <DialogTitle>{o.procedure}</DialogTitle>
          <Badge tone={STATUS_TONE[o.status]}>{t(`operations.status.${o.status}`)}</Badge>
        </div>
        <dl className="mt-4 grid gap-x-6 gap-y-2 text-sm sm:grid-cols-[10rem_1fr]">
          {facts.map(([label, value]) => (
            <React.Fragment key={label}>
              <dt className="text-muted-foreground">{label}</dt>
              <dd className="font-medium">{value}</dd>
            </React.Fragment>
          ))}
        </dl>
        {o.protocol && (
          <section className="mt-4 rounded-lg border border-border p-3">
            <div className="mb-1 text-xs font-semibold uppercase tracking-wide text-muted-foreground">{t("operations.protocol")}</div>
            <p className="whitespace-pre-line font-serif leading-relaxed">{o.protocol}</p>
          </section>
        )}
        <DialogFooter className="flex-wrap">
          {planned && mayPlan && (
            <>
              <Button variant="ghost" className="text-danger" onClick={() => setMode("cancel")}><Ban /> {t("operations.cancel")}</Button>
              <Button variant="secondary" onClick={() => setMode("edit")}><Pencil /> {t("common.edit")}</Button>
            </>
          )}
          {planned && can("OPERATIONS_WORK") && <Button onClick={() => setMode("done")}><CheckCircle2 /> {t("operations.markDone")}</Button>}
          {o.protocolEditable && <Button variant="secondary" onClick={() => setMode("protocol")}><Pencil /> {t("operations.editProtocol")}</Button>}
          {o.status === "DONE" && <Button onClick={() => setPrinting(true)} disabled={clinic.isPending}><Printer /> {t("common.print")}</Button>}
        </DialogFooter>
        {printing && <PrintPortal><OperationProtocolDocument operation={o} clinic={clinic.data} /></PrintPortal>}
      </DialogContent>
    </Dialog>
  );
}

/** Close the operation (actual times + protocol) or correct the protocol on the same day. */
function ProtocolDialog({ operation: o, closing, onClose }: { operation: Operation; closing: boolean; onClose: () => void }) {
  const { t } = useTranslation();
  const { complete, protocol: saveProtocol } = useOperationActions();
  const day = dayOf(o.plannedAt);
  const [started, setStarted] = React.useState(o.startedAt ? timeOf(o.startedAt) : timeOf(o.plannedAt));
  const [ended, setEnded] = React.useState(o.endedAt ? timeOf(o.endedAt) : timeOf(endOf(o.plannedAt, o.durationMin)));
  const [endDay, setEndDay] = React.useState(o.endedAt ? dayOf(o.endedAt) : day);
  const [text, setText] = React.useState(o.protocol ?? "");
  const mutation = closing ? complete : saveProtocol;
  const errors = fieldErrors(t, mutation.error);
  const submit = () =>
    (closing
      ? complete.mutateAsync({ id: o.id, startedAt: toInstant(day, started), endedAt: toInstant(endDay, ended), protocol: text, version: o.version })
      : saveProtocol.mutateAsync({ id: o.id, protocol: text, version: o.version })
    )
      .then(() => { toast.success(t("common.saved")); onClose(); })
      .catch(() => undefined);
  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent wide className="max-w-3xl">
        <DialogTitle>{closing ? t("operations.markDone") : t("operations.editProtocol")}</DialogTitle>
        <p className="text-sm text-muted-foreground">{o.patient?.fullName} · {o.procedure}</p>
        <div className="mt-4 space-y-4">
          {closing && (
            <div className="grid gap-4 sm:grid-cols-3">
              <Field label={t("operations.startedAt")} error={errors.startedAt}>
                <Input type="time" value={started} onChange={(e) => setStarted(e.target.value)} />
              </Field>
              <Field label={t("operations.endedAt")} error={errors.endedAt}>
                <Input type="time" value={ended} onChange={(e) => setEnded(e.target.value)} />
              </Field>
              <Field label={t("operations.endDay")}>
                <Input type="date" value={endDay} onChange={(e) => setEndDay(e.target.value)} />
              </Field>
            </div>
          )}
          <Field label={t("operations.protocol")} error={errors.protocol} hint={t("operations.protocolHint")}>
            <Textarea autoFocus value={text} onChange={(e) => setText(e.target.value)} className="min-h-[18rem] font-serif text-base leading-relaxed" />
          </Field>
          <FormError error={mutation.error} />
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button disabled={!text.trim() || mutation.isPending} onClick={() => void submit()}>{t("common.save")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
