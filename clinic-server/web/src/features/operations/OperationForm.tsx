import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { FormError } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, Select, Textarea } from "@medclinic/web-ui/components/ui/input";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { useOperationActions, useOperationRooms, useOperationStaff } from "@/api/hooks";
import type { Anesthesia, Operation } from "@/api/types";
import { PatientPicker, type PickedPatient } from "@/features/patients/PatientPicker";
import { dayOf, timeOf, toInstant } from "./time";

export const ANESTHESIA: Anesthesia[] = ["GENERAL", "SPINAL", "EPIDURAL", "LOCAL", "SEDATION", "NONE"];

/** Plan a new operation or change a planned one (patient stays fixed once planned). */
export function OperationForm({
  operation,
  day,
  patient,
  onClose,
}: {
  operation?: Operation;
  day: string;
  patient?: PickedPatient;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const { save } = useOperationActions();
  const rooms = useOperationRooms();
  const doctors = useOperationStaff(true);
  const [picked, setPicked] = React.useState<PickedPatient | null>(
    operation?.patient ? { id: operation.patient.id, fullName: operation.patient.fullName } : patient ?? null,
  );
  const [date, setDate] = React.useState(operation ? dayOf(operation.plannedAt) : day);
  const [time, setTime] = React.useState(operation ? timeOf(operation.plannedAt) : "09:00");
  const [duration, setDuration] = React.useState(String(operation?.durationMin ?? 60));
  const [procedure, setProcedure] = React.useState(operation?.procedure ?? "");
  const [roomId, setRoomId] = React.useState(operation?.roomId ?? "");
  const [surgeonId, setSurgeonId] = React.useState(operation?.surgeonId ?? "");
  const [assistants, setAssistants] = React.useState(operation?.assistants ?? "");
  const [anesthesiologistId, setAnesthesiologistId] = React.useState(operation?.anesthesiologistId ?? "");
  const [anesthesia, setAnesthesia] = React.useState<Anesthesia>(operation?.anesthesia ?? "GENERAL");
  const [note, setNote] = React.useState(operation?.note ?? "");
  const errors = fieldErrors(t, save.error);

  const submit = () =>
    save
      .mutateAsync({
        id: operation?.id,
        body: {
          patientId: picked?.id,
          roomId: roomId || undefined,
          plannedAt: date && time ? toInstant(date, time) : undefined,
          durationMin: Number(duration) || undefined,
          procedure,
          surgeonId: surgeonId || undefined,
          assistants: assistants || undefined,
          anesthesiologistId: anesthesiologistId || undefined,
          anesthesia,
          note: note || undefined,
          version: operation?.version,
        },
      })
      .then(() => { toast.success(t("common.saved")); onClose(); })
      .catch(() => undefined);

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent wide className="max-w-3xl">
        <DialogTitle>{operation ? t("operations.edit") : t("operations.plan")}</DialogTitle>
        <form
          className="mt-5 space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            void submit();
          }}
        >
          <Field label={t("operations.patient")} error={errors.patientId}>
            {operation ? <div className="font-medium">{picked?.fullName}</div> : <PatientPicker value={picked} onChange={setPicked} />}
          </Field>
          <Field label={t("operations.procedure")} error={errors.procedure}>
            <Input value={procedure} maxLength={300} onChange={(e) => setProcedure(e.target.value)} placeholder={t("operations.procedurePlaceholder")} />
          </Field>
          <div className="grid gap-4 sm:grid-cols-4">
            <Field label={t("operations.date")} error={errors.plannedAt}>
              <Input type="date" value={date} onChange={(e) => setDate(e.target.value)} />
            </Field>
            <Field label={t("operations.time")}>
              <Input type="time" value={time} onChange={(e) => setTime(e.target.value)} />
            </Field>
            <Field label={t("operations.duration")} error={errors.durationMin}>
              <Input inputMode="numeric" value={duration} onChange={(e) => setDuration(e.target.value.replace(/\D/g, "").slice(0, 4))} className="text-right" />
            </Field>
            <Field label={t("operations.room")} error={errors.roomId}>
              <Select value={roomId} onChange={(e) => setRoomId(e.target.value)}>
                <option value="">—</option>
                {(rooms.data ?? []).filter((r) => r.active || r.id === roomId).map((r) => <option key={r.id} value={r.id}>{r.name}</option>)}
              </Select>
            </Field>
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label={t("operations.surgeon")} error={errors.surgeonId}>
              <Select value={surgeonId} onChange={(e) => setSurgeonId(e.target.value)}>
                <option value="">—</option>
                {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}
              </Select>
            </Field>
            <Field label={t("operations.assistants")} error={errors.assistants}>
              <Input value={assistants} maxLength={500} onChange={(e) => setAssistants(e.target.value)} placeholder={t("operations.assistantsPlaceholder")} />
            </Field>
            <Field label={t("operations.anesthesiologist")} error={errors.anesthesiologistId}>
              <Select value={anesthesiologistId} onChange={(e) => setAnesthesiologistId(e.target.value)}>
                <option value="">—</option>
                {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}
              </Select>
            </Field>
            <Field label={t("operations.anesthesia")}>
              <Select value={anesthesia} onChange={(e) => setAnesthesia(e.target.value as Anesthesia)}>
                {ANESTHESIA.map((a) => <option key={a} value={a}>{t(`operations.anesthesiaKind.${a}`)}</option>)}
              </Select>
            </Field>
          </div>
          <Field label={t("operations.note")} error={errors.note} optional>
            <Textarea value={note} maxLength={2000} onChange={(e) => setNote(e.target.value)} className="min-h-16" />
          </Field>
          <FormError error={save.error} />
          <DialogFooter>
            <Button type="button" variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={save.isPending}>{t("common.save")}</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
