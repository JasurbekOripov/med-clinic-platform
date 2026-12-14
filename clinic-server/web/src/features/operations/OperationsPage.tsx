import { ChevronLeft, ChevronRight, Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, PageHeader, Segmented, Spinner } from "@medclinic/web-ui/components/Common";
import { ConfirmDialog } from "@medclinic/web-ui/components/ConfirmDialog";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { errorMessage } from "@medclinic/web-ui/lib/errors";
import { formatDate, todayInTashkent } from "@medclinic/web-ui/lib/format";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useOperationRoomMutations, useOperationRooms, useOperations } from "@/api/hooks";
import type { OperatingRoom, Operation } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";
import { OperationDetail, STATUS_TONE } from "./OperationDetail";
import { OperationForm } from "./OperationForm";
import { addDays, endOf, timeOf } from "./time";

/** The operating day: operations per room in time order; the Admin also sets up the rooms here. */
export function OperationsPage() {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const [tab, setTab] = React.useState<"day" | "rooms">("day");
  return (
    <>
      {can("SETTINGS_MANAGE") && (
        <div className="mb-5">
          <Segmented value={tab} onChange={setTab} options={[{ value: "day", label: t("operations.schedule") }, { value: "rooms", label: t("operations.rooms") }]} />
        </div>
      )}
      {tab === "day" ? <Schedule /> : <Rooms />}
    </>
  );
}

function Schedule() {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const today = todayInTashkent();
  const [day, setDay] = React.useState(today);
  const [planning, setPlanning] = React.useState(false);
  const [openId, setOpenId] = React.useState<string | null>(null);
  const { data, isPending, error, refetch } = useOperations(day, day);
  const rooms = useOperationRooms();
  const open = data?.find((o) => o.id === openId) ?? null;

  // One column per room that has operations that day, plus "no room" if needed.
  const groups = React.useMemo(() => {
    const list = data ?? [];
    const known = (rooms.data ?? []).map((r) => ({ key: r.id, title: r.name, items: list.filter((o) => o.roomId === r.id) }));
    const none = { key: "none", title: t("operations.noRoom"), items: list.filter((o) => !o.roomId || !(rooms.data ?? []).some((r) => r.id === o.roomId)) };
    return [...known, none].filter((g) => g.items.length > 0);
  }, [data, rooms.data, t]);

  return (
    <>
      <PageHeader
        title={t("operations.title")}
        subtitle={t("operations.subtitle")}
        actions={(can("OPERATIONS_WORK") || can("VISIT_CREATE")) && <Button size="lg" onClick={() => setPlanning(true)}><Plus /> {t("operations.plan")}</Button>}
      />
      <div className="mb-5 flex flex-wrap items-center gap-2">
        <Button size="icon" variant="secondary" aria-label={t("operations.prevDay")} onClick={() => setDay(addDays(day, -1))}><ChevronLeft /></Button>
        <Input type="date" aria-label={t("operations.date")} value={day} onChange={(e) => e.target.value && setDay(e.target.value)} className="h-9 w-44" />
        <Button size="icon" variant="secondary" aria-label={t("operations.nextDay")} onClick={() => setDay(addDays(day, 1))}><ChevronRight /></Button>
        {day !== today && <Button size="sm" variant="ghost" onClick={() => setDay(today)}>{t("reports.preset.today")}</Button>}
        <span className="ml-2 text-sm text-muted-foreground">{formatDate(day)}</span>
      </div>
      {isPending ? (
        <Spinner />
      ) : error ? (
        <ErrorState error={error} onRetry={() => void refetch()} />
      ) : groups.length === 0 ? (
        <Card><EmptyState text={t("operations.none")} /></Card>
      ) : (
        <div className="grid gap-4 lg:grid-cols-2">
          {groups.map((g) => (
            <Card key={g.key} className="overflow-hidden">
              <div className="border-b border-border bg-muted/40 px-5 py-2.5 text-sm font-semibold">{g.title}</div>
              <ul className="divide-y divide-border">
                {g.items.map((o) => <OperationRow key={o.id} operation={o} onOpen={() => setOpenId(o.id)} />)}
              </ul>
            </Card>
          ))}
        </div>
      )}
      {planning && <OperationForm day={day} onClose={() => setPlanning(false)} />}
      {open && <OperationDetail operation={open} onClose={() => setOpenId(null)} />}
    </>
  );
}

function OperationRow({ operation: o, onOpen }: { operation: Operation; onOpen: () => void }) {
  const { t } = useTranslation();
  return (
    <li>
      <button type="button" onClick={onOpen} className={cn("flex w-full items-start gap-4 px-5 py-3 text-left hover:bg-muted", o.status === "CANCELLED" && "opacity-60")}>
        <div className="w-24 shrink-0 tabular-nums">
          <div className="font-semibold">{timeOf(o.plannedAt)}</div>
          <div className="text-xs text-muted-foreground">– {timeOf(endOf(o.plannedAt, o.durationMin))}</div>
        </div>
        <div className="min-w-0 flex-1">
          <div className="truncate font-medium">{o.patient?.fullName ?? "—"}</div>
          <div className="truncate text-sm">{o.procedure}</div>
          <div className="truncate text-xs text-muted-foreground">{o.surgeonName} · {t(`operations.anesthesiaKind.${o.anesthesia}`)}</div>
        </div>
        <Badge tone={STATUS_TONE[o.status]}>{t(`operations.status.${o.status}`)}</Badge>
      </button>
    </li>
  );
}

/** Operating rooms (Admin): add, rename in place, switch off, delete when nothing is planned. */
function Rooms() {
  const { t } = useTranslation();
  const rooms = useOperationRooms();
  const { save, remove } = useOperationRoomMutations();
  const [name, setName] = React.useState("");
  const [deleting, setDeleting] = React.useState<OperatingRoom | null>(null);
  const fail = (e: unknown) => toast.error(errorMessage(t, e));
  return (
    <>
      <PageHeader title={t("operations.rooms")} subtitle={t("operations.roomsSubtitle")} />
      <form
        className="mb-4 flex max-w-xl gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          if (name.trim()) save.mutate({ body: { name, active: true } }, { onSuccess: () => setName(""), onError: fail });
        }}
      >
        <Input aria-label={t("operations.newRoom")} placeholder={t("operations.roomPlaceholder")} value={name} maxLength={100} onChange={(e) => setName(e.target.value)} />
        <Button type="submit" disabled={!name.trim()}><Plus /> {t("operations.newRoom")}</Button>
      </form>
      {rooms.isPending ? (
        <Spinner />
      ) : rooms.error ? (
        <ErrorState error={rooms.error} onRetry={() => void rooms.refetch()} />
      ) : rooms.data.length === 0 ? (
        <Card className="max-w-xl"><EmptyState text={t("operations.noRooms")} /></Card>
      ) : (
        <Card className="max-w-xl divide-y divide-border">
          {rooms.data.map((r) => (
            <div key={r.id} className={cn("flex items-center gap-3 px-4 py-2.5", !r.active && "opacity-60")}>
              <RoomName room={r} onSave={(next) => save.mutate({ id: r.id, body: { name: next, active: r.active, version: r.version } }, { onError: fail })} />
              <label className="flex shrink-0 cursor-pointer items-center gap-2 text-sm">
                <input type="checkbox" className="size-4 accent-primary" checked={r.active} onChange={(e) => save.mutate({ id: r.id, body: { name: r.name, active: e.target.checked, version: r.version } }, { onError: fail })} />
                {t("lab.activeLabel")}
              </label>
              <Button size="icon" variant="ghost" aria-label={t("common.delete")} onClick={() => setDeleting(r)}><Trash2 /></Button>
            </div>
          ))}
        </Card>
      )}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={deleting ? t("operations.confirmDeleteRoom", { name: deleting.name }) : ""}
        confirmLabel={t("common.delete")}
        danger
        onConfirm={async () => {
          if (deleting) await remove.mutateAsync({ id: deleting.id, version: deleting.version }).catch((e: unknown) => fail(e));
        }}
      />
    </>
  );
}

function RoomName({ room, onSave }: { room: OperatingRoom; onSave: (name: string) => void }) {
  const { t } = useTranslation();
  const [value, setValue] = React.useState(room.name);
  React.useEffect(() => setValue(room.name), [room.name]);
  return (
    <Input
      aria-label={t("operations.room")}
      value={value}
      maxLength={100}
      onChange={(e) => setValue(e.target.value)}
      onBlur={() => (value.trim() && value.trim() !== room.name ? onSave(value) : setValue(room.name))}
      onKeyDown={(e) => {
        if (e.key === "Enter") e.currentTarget.blur();
        if (e.key === "Escape") setValue(room.name);
      }}
      className="h-9 flex-1 border-transparent bg-transparent font-medium hover:border-border focus:border-primary"
    />
  );
}
