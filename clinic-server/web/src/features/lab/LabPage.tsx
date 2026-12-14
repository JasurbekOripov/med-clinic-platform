import { Copy, FlaskConical, Pencil, Plus, Trash2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { ConfirmDialog } from "@medclinic/web-ui/components/ConfirmDialog";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useLabSections, useLabTemplateMutations, useLabTemplates, useServices } from "@/api/hooks";
import type { LabTemplate } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";
import { Segmented } from "@medclinic/web-ui/components/Common";
import { copyOf, type FormDraft, LabFormEditor } from "./LabFormEditor";
import { Collection } from "./Collection";
import { History, type HistoryFilter, initialHistory } from "./History";
import { LabSections } from "./LabSections";
import { LabTubes } from "./LabTubes";
import { ResultEntry } from "./ResultEntry";
import { WorkList } from "./WorkList";

const MAX_BADGES = 8;

type Editing = { template?: LabTemplate; initial?: FormDraft };

/** Laboratory: the work list of paid tests (lab workers) and the result forms (who manages them). */
export function LabPage() {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const work = can("LAB_WORK");
  const collects = can("SAMPLE_COLLECT");
  const [tab, setTab] = React.useState<"work" | "history" | "collect" | "forms" | "sections" | "tubes">(work ? "work" : collects ? "collect" : "forms");
  const [openResult, setOpenResult] = React.useState<string | null>(null);
  const [history, setHistory] = React.useState<HistoryFilter>(initialHistory);
  if (openResult) return <ResultEntry id={openResult} onClose={() => setOpenResult(null)} />;
  const tabs = [
    ...(work ? [{ value: "work" as const, label: t("lab.work") }, { value: "history" as const, label: t("lab.history") }] : []),
    ...(collects ? [{ value: "collect" as const, label: t("lab.collection") }] : []),
    ...(can("LAB_TEMPLATES_MANAGE")
      ? [
          { value: "forms" as const, label: t("lab.forms") },
          { value: "sections" as const, label: t("lab.sections") },
          { value: "tubes" as const, label: t("lab.tubes") },
        ]
      : []),
  ];
  return (
    <>
      {tabs.length > 1 && <div className="mb-5"><Segmented value={tab} onChange={setTab} options={tabs} /></div>}
      {tab === "work" ? (
        <>
          <PageHeader title={t("lab.work")} subtitle={t("lab.workSubtitle")} />
          <WorkList onOpen={setOpenResult} />
        </>
      ) : tab === "history" ? (
        <>
          <PageHeader title={t("lab.history")} subtitle={t("lab.historySubtitle")} />
          <History filter={history} onChange={setHistory} onOpen={setOpenResult} />
        </>
      ) : tab === "collect" ? (
        <Collection />
      ) : tab === "sections" ? (
        <LabSections />
      ) : tab === "tubes" ? (
        <LabTubes />
      ) : (
        <LabForms />
      )}
    </>
  );
}

function LabForms() {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const manage = can("LAB_TEMPLATES_MANAGE");
  const templates = useLabTemplates();
  const services = useServices();
  const { remove } = useLabTemplateMutations();
  const [editing, setEditing] = React.useState<Editing | null>(null);
  const [deleting, setDeleting] = React.useState<LabTemplate | null>(null);
  const serviceName = new Map((services.data ?? []).map((s) => [s.id, s.name]));
  const sections = useLabSections();
  // Forms grouped under their section, in the sections' order; forms without one come last.
  const groups = [
    ...(sections.data ?? []).map((s) => ({ key: s.id, title: s.name, items: (templates.data ?? []).filter((x) => x.sectionId === s.id) })),
    { key: "none", title: t("lab.noSection"), items: (templates.data ?? []).filter((x) => !x.sectionId || !(sections.data ?? []).some((s) => s.id === x.sectionId)) },
  ].filter((g) => g.items.length > 0);

  if (editing) return <LabFormEditor template={editing.template} initial={editing.initial} onClose={() => setEditing(null)} />;

  return (
    <>
      <PageHeader
        title={t("lab.forms")}
        subtitle={t("lab.formsSubtitle")}
        actions={manage && <Button size="lg" onClick={() => setEditing({})}><Plus /> {t("lab.newForm")}</Button>}
      />
      {templates.isPending ? (
        <Spinner />
      ) : templates.error ? (
        <ErrorState error={templates.error} onRetry={() => void templates.refetch()} />
      ) : templates.data.length === 0 ? (
        <Card><EmptyState text={t("lab.noForms")} action={manage ? <p className="text-sm">{t("lab.noFormsHint")}</p> : undefined} /></Card>
      ) : (
        <div className="space-y-6">
          {groups.map((g) => (
            <section key={g.key}>
              {(groups.length > 1 || g.key !== "none") && <h2 className="mb-2 text-sm font-semibold uppercase tracking-wide text-muted-foreground">{g.title}</h2>}
              <div className="grid gap-4 md:grid-cols-2">
          {g.items.map((x) => (
            <Card key={x.id} className={cn("p-5", !x.active && "opacity-60")}>
              <div className="flex items-start gap-3">
                <div className="flex size-10 shrink-0 items-center justify-center rounded-xl bg-primary/10 text-primary"><FlaskConical className="size-5" aria-hidden /></div>
                <div className="min-w-0 flex-1">
                  <div className="font-semibold">{x.name} {!x.active && <Badge tone="gray" className="ml-1">{t("catalog.inactive")}</Badge>}</div>
                  <div className="text-sm text-muted-foreground">
                    {t("lab.rowsCount", { count: x.rows.filter((r) => r.kind !== "HEADER").length })} · {t("lab.versionShort", { version: x.versionNo })}
                  </div>
                </div>
                {manage && (
                  <>
                    <Button size="icon" variant="ghost" aria-label={t("common.edit")} onClick={() => setEditing({ template: x })}><Pencil /></Button>
                    <Button size="icon" variant="ghost" aria-label={t("lab.copyForm")} title={t("lab.copyForm")} onClick={() => setEditing({ initial: copyOf(x, t("lab.copySuffix")) })}><Copy /></Button>
                    <Button size="icon" variant="ghost" aria-label={t("common.delete")} onClick={() => setDeleting(x)}><Trash2 /></Button>
                  </>
                )}
              </div>
              <div className="mt-3 flex flex-wrap gap-1.5">
                {x.services.length === 0 ? (
                  <span className="text-xs text-amber-700">{t("lab.noServicesLinked")}</span>
                ) : (
                  <>
                    {/* A shared form can hold dozens of tests: the first few, then how many more. */}
                    {x.services.slice(0, MAX_BADGES).map((l) => <Badge key={l.serviceId} tone="gray">{serviceName.get(l.serviceId) ?? "—"}</Badge>)}
                    {x.services.length > MAX_BADGES && <Badge tone="gray">{t("lab.moreServices", { count: x.services.length - MAX_BADGES })}</Badge>}
                  </>
                )}
              </div>
            </Card>
          ))}
              </div>
            </section>
          ))}
        </div>
      )}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={deleting ? t("lab.confirmDelete", { name: deleting.name }) : ""}
        description={t("lab.deleteHint")}
        confirmLabel={t("common.delete")}
        danger
        onConfirm={async () => {
          if (!deleting) return;
          await remove.mutateAsync({ id: deleting.id, version: deleting.version });
          toast.success(t("common.saved"));
        }}
      />
    </>
  );
}
