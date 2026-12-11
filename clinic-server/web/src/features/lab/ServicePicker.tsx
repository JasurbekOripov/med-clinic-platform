import { Search, Wand2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { cn } from "@medclinic/web-ui/lib/utils";
import type { FormRow } from "@/api/types";
import { type Links, matchByName, normName } from "./serviceLinks";

type Service = { id: string; name: string; groupName?: string };

/**
 * Which price-list services are filled in with this form, and which rows each one fills. A test priced on its own
 * (ALT) fills its own row of a shared form (Biokimyo); a panel (complete blood count) fills the whole form.
 */
export function ServicePicker({
  services,
  rows,
  links,
  onChange,
  takenBy,
  errorAt,
}: {
  services: Service[];
  rows: FormRow[];
  links: Links;
  onChange: (links: Links) => void;
  /** The other form a service already belongs to. */
  takenBy: Map<string, string>;
  errorAt: (path: string) => string | undefined;
}) {
  const { t } = useTranslation();
  const [query, setQuery] = React.useState("");
  const [open, setOpen] = React.useState<string | null>(null);
  const valueRows = rows.filter((r) => r.kind !== "HEADER" && r.name.trim());
  const rowName = new Map(valueRows.map((r) => [r.id, r.name]));
  const q = normName(query);
  // Linked services first, so the lab sees at a glance what the form covers.
  const shown = services
    .filter((s) => !q || normName(s.name).includes(q))
    .sort((a, b) => Number(links.has(b.id)) - Number(links.has(a.id)));
  const indexOf = (id: string) => [...links.keys()].indexOf(id);

  const toggle = (id: string, on: boolean) => {
    const next = new Map(links);
    if (on) next.set(id, null);
    else next.delete(id);
    onChange(next);
    setOpen(on ? id : null);
  };
  const setRows = (id: string, chosen: string[] | null) => onChange(new Map(links).set(id, chosen));
  const autoLink = () => {
    const { links: next, added } = matchByName(rows, services, links, (id) => takenBy.has(id));
    onChange(next);
    if (added > 0) toast.success(t("lab.autoLinked", { count: added }));
    else toast.info(t("lab.autoLinkedNone"));
  };

  return (
    <div>
      <div className="mb-1.5 flex items-center justify-between gap-2">
        <span className="text-sm font-medium">{t("lab.services")}</span>
        <Button type="button" size="sm" variant="secondary" onClick={autoLink} title={t("lab.autoLinkHint")}>
          <Wand2 /> {t("lab.autoLink")}
        </Button>
      </div>
      <div className="relative mb-2">
        <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
        <Input value={query} onChange={(e) => setQuery(e.target.value)} placeholder={t("lab.findService")} aria-label={t("lab.findService")} className="h-9 pl-9" />
      </div>
      <div className="max-h-80 overflow-y-auto rounded-lg border border-border">
        {shown.length === 0 ? (
          <p className="px-3 py-2 text-sm text-muted-foreground">{t("queues.noServices")}</p>
        ) : (
          shown.map((s) => {
            const other = takenBy.get(s.id);
            const linked = links.has(s.id);
            const chosen = links.get(s.id);
            const error = linked ? errorAt(`services[${indexOf(s.id)}].rowIds`) : undefined;
            const summary = chosen === null ? t("lab.wholeForm") : (chosen ?? []).map((id) => rowName.get(id)).filter(Boolean).join(", ") || t("lab.noRowsChosen");
            return (
              <div key={s.id} className={cn("border-b border-border last:border-b-0", linked && "bg-primary/5")}>
                <div className={cn("flex items-center gap-3 px-3 py-1.5 text-sm", other && "opacity-60")}>
                  <input
                    type="checkbox"
                    aria-label={s.name}
                    className="size-4 accent-primary"
                    disabled={Boolean(other)}
                    checked={linked}
                    onChange={(e) => toggle(s.id, e.target.checked)}
                  />
                  <span className="min-w-0 flex-1 truncate">
                    {s.name} {s.groupName && <span className="text-xs text-muted-foreground">· {s.groupName}</span>}
                  </span>
                  {other && <span className="shrink-0 text-xs text-muted-foreground">{other}</span>}
                  {linked && (
                    <button
                      type="button"
                      onClick={() => setOpen(open === s.id ? null : s.id)}
                      aria-expanded={open === s.id}
                      className={cn("max-w-[50%] shrink-0 truncate rounded-md px-2 py-0.5 text-xs hover:bg-muted", error ? "text-danger" : "text-primary")}
                    >
                      {summary}
                    </button>
                  )}
                </div>
                {error && <p className="px-10 pb-1 text-xs font-medium text-danger">{error}</p>}
                {linked && open === s.id && (
                  <div className="space-y-1 px-10 pb-2 text-sm">
                    <label className="flex cursor-pointer items-center gap-2">
                      <input type="radio" className="accent-primary" checked={chosen === null} onChange={() => setRows(s.id, null)} />
                      {t("lab.wholeForm")}
                    </label>
                    <label className="flex cursor-pointer items-center gap-2">
                      <input type="radio" className="accent-primary" checked={chosen !== null} onChange={() => setRows(s.id, chosen ?? [])} />
                      {t("lab.someRows")}
                    </label>
                    {chosen !== null && (
                      <div className="grid gap-x-4 gap-y-1 pl-6 sm:grid-cols-2">
                        {valueRows.map((r) => (
                          <label key={r.id} className="flex cursor-pointer items-center gap-2">
                            <input
                              type="checkbox"
                              className="size-4 accent-primary"
                              checked={chosen?.includes(r.id) ?? false}
                              onChange={(e) => setRows(s.id, e.target.checked ? [...(chosen ?? []), r.id] : (chosen ?? []).filter((x) => x !== r.id))}
                            />
                            <span className="truncate">{r.name}</span>
                          </label>
                        ))}
                      </div>
                    )}
                  </div>
                )}
              </div>
            );
          })
        )}
      </div>
      {errorAt("services") && <p className="mt-1 text-xs font-medium text-danger">{errorAt("services")}</p>}
      <p className="mt-1 text-xs text-muted-foreground">{t("lab.servicesHint")}</p>
    </div>
  );
}
