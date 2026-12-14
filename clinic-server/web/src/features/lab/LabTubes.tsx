import { Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { ConfirmDialog } from "@medclinic/web-ui/components/ConfirmDialog";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input, Select } from "@medclinic/web-ui/components/ui/input";
import { errorMessage } from "@medclinic/web-ui/lib/errors";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useLabTemplates, useLabTubeMutations, useLabTubes } from "@/api/hooks";
import type { LabTubeType, TubeColor } from "@/api/types";
import { TUBE_COLORS, TubeDot } from "./TubeChip";

/** The lab's own tube types (name + cap colour): add, rename in place, recolour, switch off, delete when unused. */
export function LabTubes() {
  const { t } = useTranslation();
  const tubes = useLabTubes();
  const templates = useLabTemplates();
  const { save, remove } = useLabTubeMutations();
  const [name, setName] = React.useState("");
  const [color, setColor] = React.useState<TubeColor>("RED");
  const [deleting, setDeleting] = React.useState<LabTubeType | null>(null);
  const formsIn = (id: string) => (templates.data ?? []).filter((x) => x.tubeTypeId === id).length;
  const fail = (e: unknown) => toast.error(errorMessage(t, e));
  const put = (x: LabTubeType, patch: Partial<Pick<LabTubeType, "name" | "color" | "active">>) =>
    save.mutate({ id: x.id, body: { name: x.name, color: x.color, active: x.active, version: x.version, ...patch } }, { onError: fail });

  return (
    <>
      <PageHeader title={t("lab.tubes")} subtitle={t("lab.tubesSubtitle")} />
      <form
        className="mb-4 flex max-w-2xl flex-wrap gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          if (!name.trim()) return;
          save.mutate({ body: { name, color, active: true } }, { onSuccess: () => { setName(""); toast.success(t("common.saved")); }, onError: fail });
        }}
      >
        <Input aria-label={t("lab.tubeName")} placeholder={t("lab.tubePlaceholder")} value={name} maxLength={60} onChange={(e) => setName(e.target.value)} className="min-w-48 flex-1" />
        <ColorSelect value={color} onChange={setColor} />
        <Button type="submit" disabled={!name.trim()}><Plus /> {t("lab.newTube")}</Button>
      </form>
      {tubes.isPending ? (
        <Spinner />
      ) : tubes.error ? (
        <ErrorState error={tubes.error} onRetry={() => void tubes.refetch()} />
      ) : tubes.data.length === 0 ? (
        <Card className="max-w-2xl"><EmptyState text={t("lab.noTubes")} /></Card>
      ) : (
        <Card className="max-w-2xl divide-y divide-border">
          {tubes.data.map((x) => (
            <div key={x.id} className={cn("flex flex-wrap items-center gap-3 px-4 py-2.5", !x.active && "opacity-60")}>
              <TubeDot color={x.color} />
              <TubeName tube={x} onSave={(next) => put(x, { name: next })} />
              <ColorSelect value={x.color} onChange={(c) => put(x, { color: c })} />
              <span className="shrink-0 text-xs text-muted-foreground">{t("lab.formsCountShort", { count: formsIn(x.id) })}</span>
              <label className="flex shrink-0 cursor-pointer items-center gap-2 text-sm">
                <input type="checkbox" className="size-4 accent-primary" checked={x.active} onChange={(e) => put(x, { active: e.target.checked })} />
                {t("lab.activeLabel")}
              </label>
              <Button size="icon" variant="ghost" aria-label={t("common.delete")} onClick={() => setDeleting(x)}><Trash2 /></Button>
            </div>
          ))}
        </Card>
      )}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={deleting ? t("lab.confirmDeleteTube", { name: deleting.name }) : ""}
        confirmLabel={t("common.delete")}
        danger
        onConfirm={async () => {
          if (!deleting) return;
          await remove.mutateAsync({ id: deleting.id, version: deleting.version }).catch((e: unknown) => fail(e));
        }}
      />
    </>
  );
}

function ColorSelect({ value, onChange }: { value: TubeColor; onChange: (c: TubeColor) => void }) {
  const { t } = useTranslation();
  return (
    <Select aria-label={t("lab.tubeColor")} value={value} onChange={(e) => onChange(e.target.value as TubeColor)} className="h-9 w-40">
      {TUBE_COLORS.map((c) => <option key={c} value={c}>{t(`lab.tubeColors.${c}`)}</option>)}
    </Select>
  );
}

/** Renamed on blur or Enter; Escape restores the saved name. */
function TubeName({ tube, onSave }: { tube: LabTubeType; onSave: (name: string) => void }) {
  const { t } = useTranslation();
  const [value, setValue] = React.useState(tube.name);
  React.useEffect(() => setValue(tube.name), [tube.name]);
  const commit = () => {
    if (value.trim() && value.trim() !== tube.name) onSave(value);
    else setValue(tube.name);
  };
  return (
    <Input
      aria-label={t("lab.tubeName")}
      value={value}
      maxLength={60}
      onChange={(e) => setValue(e.target.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === "Enter") e.currentTarget.blur();
        if (e.key === "Escape") setValue(tube.name);
      }}
      className="h-9 min-w-40 flex-1 border-transparent bg-transparent font-medium hover:border-border focus:border-primary"
    />
  );
}
