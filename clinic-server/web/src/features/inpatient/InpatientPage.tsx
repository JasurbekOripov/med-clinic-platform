import { BedDouble, LogOut, Pencil, Plus, Search, Settings2, Stethoscope, UserRound } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { Link } from "react-router";
import { toast } from "sonner";
import { EmptyState, ErrorState, FormError, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { ConfirmDialog } from "@medclinic/web-ui/components/ConfirmDialog";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, MoneyInput, Select, Textarea } from "@medclinic/web-ui/components/ui/input";
import { errorMessage, fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useDoctors, useInpatientActions, usePatients, useWardBoard, useWards } from "@/api/hooks";
import type { Stay, Ward } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";

/** Wards and beds at a glance. Medical staff see only inpatients with a paid bed-day (the server decides). */
export function InpatientPage() {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const board = useWardBoard();
  const [setup, setSetup] = React.useState(false);
  const [admitting, setAdmitting] = React.useState<{ ward: Ward; bedNo: number } | null>(null);
  const [opened, setOpened] = React.useState<string | null>(null);

  if (setup) return <WardSetup onClose={() => setSetup(false)} />;
  const openStay = board.data?.flatMap((w) => w.beds).find((b) => b.stay?.id === opened)?.stay ?? null;

  return (
    <>
      <PageHeader
        title={t("inpatient.title")}
        subtitle={t("inpatient.subtitle")}
        actions={can("SETTINGS_MANAGE") && <Button variant="secondary" onClick={() => setSetup(true)}><Settings2 /> {t("inpatient.wards")}</Button>}
      />
      {board.isPending ? (
        <Spinner />
      ) : board.error ? (
        <ErrorState error={board.error} onRetry={() => void board.refetch()} />
      ) : board.data.length === 0 ? (
        <Card><EmptyState text={t("inpatient.noWards")} /></Card>
      ) : (
        <div className="space-y-5">
          {board.data.map(({ ward, beds }) => {
            const free = beds.filter((b) => !b.stay).length;
            return (
              <Card key={ward.id} className="p-5">
                <div className="mb-3 flex items-center gap-2">
                  <h2 className="flex-1 text-lg font-semibold">{ward.name}</h2>
                  <Badge tone={free > 0 ? "green" : "gray"}>{t("inpatient.freeBeds", { count: free, total: beds.length })}</Badge>
                </div>
                <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
                  {beds.map((b) =>
                    b.stay ? (
                      <button
                        key={b.bedNo}
                        type="button"
                        onClick={() => setOpened(b.stay!.id)}
                        className="rounded-xl border border-border bg-surface p-3 text-left shadow-sm transition-colors hover:border-primary"
                      >
                        <div className="flex items-center gap-2 text-xs text-muted-foreground"><BedDouble className="size-4" aria-hidden /> {t("inpatient.bed", { no: b.bedNo })}</div>
                        <div className="mt-1 truncate font-semibold">{b.stay.patient?.fullName}</div>
                        <div className="mt-1 flex flex-wrap gap-1">
                          <Badge tone="blue">{t("inpatient.dayN", { n: b.stay.usedDays })}</Badge>
                          {/* One money badge: days already spent but not paid (red), otherwise how many days are paid. */}
                          {b.stay.usedDays > b.stay.paidDays ? (
                            <Badge tone="red">{t("inpatient.owesDays", { count: b.stay.usedDays - b.stay.paidDays })}</Badge>
                          ) : (
                            <Badge tone="green">{t("inpatient.paidUpTo", { count: b.stay.paidDays })}</Badge>
                          )}
                        </div>
                      </button>
                    ) : (
                      <button
                        key={b.bedNo}
                        type="button"
                        disabled={!can("VISIT_CREATE") || !ward.active}
                        onClick={() => setAdmitting({ ward, bedNo: b.bedNo })}
                        className="flex min-h-24 flex-col items-center justify-center gap-1 rounded-xl border border-dashed border-border p-3 text-sm text-muted-foreground transition-colors enabled:hover:border-primary enabled:hover:text-primary disabled:cursor-default"
                      >
                        <BedDouble className="size-5" aria-hidden />
                        {t("inpatient.bed", { no: b.bedNo })} · {t("inpatient.free")}
                        {can("VISIT_CREATE") && ward.active && <span className="text-xs">{t("inpatient.admitHere")}</span>}
                      </button>
                    ),
                  )}
                </div>
              </Card>
            );
          })}
        </div>
      )}
      {admitting && <AdmitDialog ward={admitting.ward} bedNo={admitting.bedNo} onClose={() => setAdmitting(null)} />}
      {openStay && <StayDialog stay={openStay} onClose={() => setOpened(null)} />}
    </>
  );
}

/** Reception: pick the patient (search like on the patients page) and how many days to bill now. */
export function AdmitDialog({ ward, bedNo, patient, onClose }: { ward?: Ward; bedNo?: number; patient?: { id: string; fullName: string }; onClose: () => void }) {
  const { t } = useTranslation();
  const { admit } = useInpatientActions();
  const wards = useWards();
  const board = useWardBoard();
  const [text, setText] = React.useState("");
  const [chosen, setChosen] = React.useState<{ id: string; fullName: string } | null>(patient ?? null);
  const [wardId, setWardId] = React.useState(ward?.id ?? "");
  const [bed, setBed] = React.useState<number | null>(bedNo ?? null);
  const [doctorId, setDoctorId] = React.useState("");
  const [days, setDays] = React.useState("1");
  const search = usePatients({ q: text.trim() || undefined, page: 0 });
  const freeBeds = (board.data ?? []).find((w) => w.ward.id === wardId)?.beds.filter((b) => !b.stay).map((b) => b.bedNo) ?? [];

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("inpatient.admitTitle")}</DialogTitle>
        <div className="mt-5 space-y-4">
          {!patient && (
            <div>
              {chosen ? (
                <div className="flex items-center gap-2 rounded-lg bg-muted px-3 py-2">
                  <UserRound className="size-4" aria-hidden /> <span className="flex-1 font-medium">{chosen.fullName}</span>
                  <Button size="sm" variant="ghost" onClick={() => setChosen(null)}>{t("common.edit")}</Button>
                </div>
              ) : (
                <>
                  <div className="relative">
                    <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
                    <Input autoFocus type="search" value={text} onChange={(e) => setText(e.target.value)} placeholder={t("patients.searchPlaceholder")} className="pl-9" />
                  </div>
                  <ul className="mt-2 max-h-52 overflow-y-auto rounded-lg border border-border">
                    {(search.data?.items ?? []).slice(0, 8).map((p) => (
                      <li key={p.id}>
                        <button type="button" onClick={() => setChosen({ id: p.id, fullName: p.fullName })} className="w-full px-3 py-2 text-left text-sm hover:bg-muted">
                          {p.fullName} <span className="text-muted-foreground">· {t("patients.card")} {p.cardNo}</span>
                        </button>
                      </li>
                    ))}
                  </ul>
                </>
              )}
            </div>
          )}
          {patient && <div className="font-medium">{patient.fullName}</div>}
          <div className="grid grid-cols-3 gap-3">
            <Field label={t("inpatient.ward")} className="col-span-2">
              <Select value={wardId} onChange={(e) => { setWardId(e.target.value); setBed(null); }}>
                <option value="">—</option>
                {(wards.data ?? []).filter((w) => w.active).map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
              </Select>
            </Field>
            <Field label={t("inpatient.bedLabel")}>
              <Select value={bed ?? ""} onChange={(e) => setBed(e.target.value ? Number(e.target.value) : null)}>
                <option value="">—</option>
                {freeBeds.concat(bedNo && wardId === ward?.id && !freeBeds.includes(bedNo) ? [bedNo] : []).map((n) => <option key={n} value={n}>{n}</option>)}
              </Select>
            </Field>
          </div>
          <DoctorSelect value={doctorId} onChange={setDoctorId} />
          <Field label={t("inpatient.daysToBill")} hint={t("inpatient.daysHint")}>
            <Input inputMode="numeric" value={days} onChange={(e) => setDays(e.target.value.replace(/\D/g, "").slice(0, 2))} className="w-24 text-right" />
          </Field>
          <FormError error={admit.error} />
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button
            disabled={!chosen || !wardId || !bed || !days || admit.isPending}
            onClick={() =>
              admit.mutate({ patientId: chosen!.id, wardId, bedNo: bed!, days: Number(days), doctorId: doctorId || null }, { onSuccess: () => { toast.success(t("inpatient.admitted")); onClose(); } })
            }
          >
            <BedDouble /> {t("inpatient.admit")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * The doctor who sent the patient in (owner, 2026-12-23): earns the inpatient pay the Admin sets on the salary page.
 * May stay empty, when nobody sent the patient.
 */
function DoctorSelect({ value, onChange, disabled }: { value: string; onChange: (id: string) => void; disabled?: boolean }) {
  const { t } = useTranslation();
  const doctors = useDoctors();
  return (
    <Field label={t("inpatient.doctor")} hint={t("inpatient.doctorHint")}>
      <Select value={value} disabled={disabled} onChange={(e) => onChange(e.target.value)}>
        <option value="">{t("inpatient.noDoctor")}</option>
        {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{d.fullName}</option>)}
        {value && doctors.data && !doctors.data.some((d) => d.id === value) && <option value={value}>{t("inpatient.formerDoctor")}</option>}
      </Select>
    </Field>
  );
}

function StayDialog({ stay, onClose }: { stay: Stay; onClose: () => void }) {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const { addDays, discharge, note, setDoctor } = useInpatientActions();
  const [days, setDays] = React.useState("1");
  const [text, setText] = React.useState("");
  const [discharging, setDischarging] = React.useState(false);
  const reception = can("VISIT_CREATE");
  const kind = can("CONSULTATION_WRITE") ? "INSTRUCTION" : can("INPATIENT_WORK") ? "NURSE_NOTE" : null;

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent wide className="max-w-3xl">
        <DialogTitle>
          {stay.patient && <Link to={`/patients/${stay.patient.id}`} className="hover:underline">{stay.patient.fullName}</Link>}
        </DialogTitle>
        <div className="mt-1 text-sm text-muted-foreground">
          {stay.wardName} · {t("inpatient.bed", { no: stay.bedNo })} · {t("inpatient.admittedAt", { time: formatDateTime(stay.admittedAt) })}
        </div>
        <div className="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
          <Stat label={t("inpatient.usedDays")} value={stay.usedDays} />
          <Stat label={t("inpatient.billedDays")} value={stay.billedDays} />
          <Stat label={t("inpatient.paidDays")} value={stay.paidDays} />
          <Stat label={t("inpatient.unpaidDaysLabel")} value={stay.unpaidDays} warn={stay.unpaidDays > 0} />
        </div>
        {reception ? (
          <div className="mt-4 max-w-sm">
            <DoctorSelect
              value={stay.doctorId ?? ""}
              disabled={setDoctor.isPending}
              onChange={(id) =>
                setDoctor.mutate({ id: stay.id, doctorId: id || null, version: stay.version }, { onSuccess: () => toast.success(t("inpatient.doctorSaved")), onError: (e) => toast.error(errorMessage(t, e)) })
              }
            />
          </div>
        ) : (
          stay.doctorName && <div className="mt-3 text-sm"><span className="text-muted-foreground">{t("inpatient.doctor")}:</span> <span className="font-medium">{stay.doctorName}</span></div>
        )}
        {reception && stay.status === "ADMITTED" && (
          <div className="mt-4 flex flex-wrap items-end gap-2 rounded-lg bg-muted/60 p-3">
            <Field label={t("inpatient.addDays")}>
              <Input inputMode="numeric" value={days} onChange={(e) => setDays(e.target.value.replace(/\D/g, "").slice(0, 2))} className="w-20 text-right" />
            </Field>
            <Button
              variant="secondary"
              disabled={!days || addDays.isPending}
              onClick={() => addDays.mutate({ id: stay.id, days: Number(days), version: stay.version }, { onSuccess: () => toast.success(t("inpatient.daysAdded")), onError: (e) => toast.error(errorMessage(t, e)) })}
            >
              <Plus /> {t("inpatient.addDaysButton")}
            </Button>
            <span className="flex-1" />
            <Button variant="secondary" className="text-danger" onClick={() => setDischarging(true)}><LogOut /> {t("inpatient.discharge")}</Button>
          </div>
        )}

        <div className="mt-5">
          <h3 className="mb-2 flex items-center gap-2 font-semibold"><Stethoscope className="size-4 text-primary" aria-hidden /> {t("inpatient.instructions")}</h3>
          {stay.notes.length === 0 ? (
            <p className="text-sm text-muted-foreground">{t("inpatient.noNotes")}</p>
          ) : (
            <ul className="max-h-72 space-y-2 overflow-y-auto">
              {stay.notes.map((n) => (
                <li key={n.id} className={cn("rounded-lg px-3 py-2 text-sm", n.kind === "INSTRUCTION" ? "bg-primary/5" : "ml-6 bg-muted")}>
                  <div className="text-xs text-muted-foreground">{formatDateTime(n.createdAt)} · {n.authorName} · {t(`inpatient.noteKind.${n.kind}`)}</div>
                  <div className="whitespace-pre-line">{n.text}</div>
                </li>
              ))}
            </ul>
          )}
          {kind && stay.status === "ADMITTED" && (
            <div className="mt-3 flex gap-2">
              <Textarea value={text} maxLength={4000} placeholder={t(kind === "INSTRUCTION" ? "inpatient.instructionPlaceholder" : "inpatient.notePlaceholder")} onChange={(e) => setText(e.target.value)} className="min-h-16" />
              <Button
                disabled={!text.trim() || note.isPending}
                onClick={() => note.mutate({ id: stay.id, kind, text }, { onSuccess: () => setText(""), onError: (e) => toast.error(errorMessage(t, e)) })}
              >
                {t("common.save")}
              </Button>
            </div>
          )}
        </div>
        <DialogFooter><Button variant="ghost" onClick={onClose}>{t("common.close")}</Button></DialogFooter>
        <ConfirmDialog
          open={discharging}
          onOpenChange={setDischarging}
          title={t("inpatient.dischargeConfirm", { name: stay.patient?.fullName, days: stay.usedDays })}
          description={t("inpatient.dischargeHint")}
          confirmLabel={t("inpatient.discharge")}
          onConfirm={async () => {
            await discharge.mutateAsync({ id: stay.id, version: stay.version });
            toast.success(t("inpatient.discharged"));
            onClose();
          }}
        />
      </DialogContent>
    </Dialog>
  );
}

function Stat({ label, value, warn }: { label: string; value: number; warn?: boolean }) {
  return (
    <div className={cn("rounded-lg border border-border px-3 py-2", warn && "border-amber-300 bg-amber-50")}>
      <div className="text-xs text-muted-foreground">{label}</div>
      <div className="text-xl font-semibold tabular-nums">{value}</div>
    </div>
  );
}

/** Admin: wards with their beds and the price per bed-day, typed here (owner, 2026-12-19: no service in Narxlar). */
function WardSetup({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation();
  const wards = useWards();
  const [editing, setEditing] = React.useState<Ward | "new" | null>(null);
  return (
    <>
      <button type="button" onClick={onClose} className="mb-4 text-sm text-muted-foreground hover:text-foreground">← {t("inpatient.title")}</button>
      <PageHeader title={t("inpatient.wards")} subtitle={t("inpatient.wardsHint")} actions={<Button size="lg" onClick={() => setEditing("new")}><Plus /> {t("inpatient.newWard")}</Button>} />
      {wards.isPending ? <Spinner /> : (
        <div className="grid gap-4 md:grid-cols-2">
          {(wards.data ?? []).map((w) => {
            return (
              <Card key={w.id} className={cn("flex items-start gap-3 p-5", !w.active && "opacity-60")}>
                <BedDouble className="mt-1 size-5 text-primary" aria-hidden />
                <div className="flex-1">
                  <div className="font-semibold">{w.name}</div>
                  <div className="text-sm text-muted-foreground">{t("inpatient.bedsCount", { count: w.beds })} · {t("inpatient.pricePerDay", { price: formatAmount(w.price) })}</div>
                </div>
                <Button size="icon" variant="ghost" aria-label={t("common.edit")} onClick={() => setEditing(w)}><Pencil /></Button>
              </Card>
            );
          })}
        </div>
      )}
      {editing && <WardDialog ward={editing === "new" ? undefined : editing} onClose={() => setEditing(null)} />}
    </>
  );
}

function WardDialog({ ward, onClose }: { ward?: Ward; onClose: () => void }) {
  const { t } = useTranslation();
  const { saveWard } = useInpatientActions();
  const [name, setName] = React.useState(ward?.name ?? "");
  const [beds, setBeds] = React.useState(String(ward?.beds ?? 2));
  const [price, setPrice] = React.useState<number | null>(ward?.price ?? null);
  const [active, setActive] = React.useState(ward?.active ?? true);
  const errors = fieldErrors(t, saveWard.error);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{ward ? t("inpatient.editWard") : t("inpatient.newWard")}</DialogTitle>
        <div className="mt-5 space-y-4">
          <Field label={t("inpatient.wardName")} error={errors.name}><Input autoFocus value={name} maxLength={100} onChange={(e) => setName(e.target.value)} /></Field>
          <Field label={t("inpatient.bedsLabel")} error={errors.beds}><Input inputMode="numeric" value={beds} onChange={(e) => setBeds(e.target.value.replace(/\D/g, "").slice(0, 3))} className="w-24 text-right" /></Field>
          <Field label={t("inpatient.bedDayPrice")} error={errors.price} hint={t("inpatient.bedDayPriceHint")}>
            <MoneyInput value={price} onValueChange={setPrice} suffix={t("common.sum")} className="w-48" />
          </Field>
          <label className="flex items-center gap-3 text-sm"><input type="checkbox" className="size-4 accent-primary" checked={active} onChange={(e) => setActive(e.target.checked)} /> {t("catalog.activeLabel")}</label>
          <FormError error={saveWard.error} />
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button
            disabled={!name.trim() || !beds || price == null || saveWard.isPending}
            onClick={() => saveWard.mutate({ id: ward?.id, name, beds: Number(beds), price: price ?? undefined, active, version: ward?.version }, { onSuccess: () => { toast.success(t("common.saved")); onClose(); } })}
          >
            {t("common.save")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
