import { Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { ConfirmDialog } from "@medclinic/web-ui/components/ConfirmDialog";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { errorMessage } from "@medclinic/web-ui/lib/errors";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useLabSectionMutations, useLabSections, useLabTemplates } from "@/api/hooks";
import type { LabSection } from "@/api/types";

/** The lab's own sections (IXLA, IFA, ...): add, rename in place, switch off, delete when empty. */
export function LabSections() {
  const { t } = useTranslation();
  const sections = useLabSections();
  const templates = useLabTemplates();
  const { save, remove } = useLabSectionMutations();
  const [name, setName] = React.useState("");
  const [deleting, setDeleting] = React.useState<LabSection | null>(null);
  const formsIn = (id: string) => (templates.data ?? []).filter((x) => x.sectionId === id).length;
  const fail = (e: unknown) => toast.error(errorMessage(t, e));

  const add = () => {
    if (!name.trim()) return;
    save.mutate({ body: { name, active: true } }, { onSuccess: () => { setName(""); toast.success(t("common.saved")); }, onError: fail });
  };

  return (
    <>
      <PageHeader title={t("lab.sections")} subtitle={t("lab.sectionsSubtitle")} />
      <form
        className="mb-4 flex max-w-xl gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          add();
        }}
      >
        <Input aria-label={t("lab.newSection")} placeholder={t("lab.sectionPlaceholder")} value={name} maxLength={60} onChange={(e) => setName(e.target.value)} />
        {/* Not blocked while the previous add is still refreshing the list: a fast second Enter must not be lost. */}
        <Button type="submit" disabled={!name.trim()}><Plus /> {t("lab.newSection")}</Button>
      </form>
      {sections.isPending ? (
        <Spinner />
      ) : sections.error ? (
        <ErrorState error={sections.error} onRetry={() => void sections.refetch()} />
      ) : sections.data.length === 0 ? (
        <Card className="max-w-xl"><EmptyState text={t("lab.noSections")} /></Card>
      ) : (
        <Card className="max-w-xl divide-y divide-border">
          {sections.data.map((s) => (
            <div key={s.id} className={cn("flex items-center gap-3 px-4 py-2.5", !s.active && "opacity-60")}>
              <SectionName section={s} onSave={(next) => save.mutate({ id: s.id, body: { name: next, active: s.active, version: s.version } }, { onError: fail })} />
              <span className="shrink-0 text-xs text-muted-foreground">{t("lab.formsCountShort", { count: formsIn(s.id) })}</span>
              <label className="flex shrink-0 cursor-pointer items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  className="size-4 accent-primary"
                  checked={s.active}
                  onChange={(e) => save.mutate({ id: s.id, body: { name: s.name, active: e.target.checked, version: s.version } }, { onError: fail })}
                />
                {t("lab.activeLabel")}
              </label>
              <Button size="icon" variant="ghost" aria-label={t("common.delete")} onClick={() => setDeleting(s)}><Trash2 /></Button>
            </div>
          ))}
        </Card>
      )}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={deleting ? t("lab.confirmDeleteSection", { name: deleting.name }) : ""}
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

/** Renamed on blur or Enter; Escape restores the saved name. */
function SectionName({ section, onSave }: { section: LabSection; onSave: (name: string) => void }) {
  const { t } = useTranslation();
  const [value, setValue] = React.useState(section.name);
  React.useEffect(() => setValue(section.name), [section.name]);
  const commit = () => {
    if (value.trim() && value.trim() !== section.name) onSave(value);
    else setValue(section.name);
  };
  return (
    <Input
      aria-label={t("lab.section")}
      value={value}
      maxLength={60}
      onChange={(e) => setValue(e.target.value)}
      onBlur={commit}
      onKeyDown={(e) => {
        if (e.key === "Enter") e.currentTarget.blur();
        if (e.key === "Escape") setValue(section.name);
      }}
      className="h-9 flex-1 border-transparent bg-transparent font-medium hover:border-border focus:border-primary"
    />
  );
}
