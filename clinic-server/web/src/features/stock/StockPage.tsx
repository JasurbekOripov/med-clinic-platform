import { ArrowDownToLine, ArrowUpFromLine, ClipboardCheck, History, Package, Pencil, Plus, Search, Trash2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, FormError, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { ConfirmDialog } from "@medclinic/web-ui/components/ConfirmDialog";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge, type BadgeTone } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, MoneyInput } from "@medclinic/web-ui/components/ui/input";
import { Table, Td, Th, Tr } from "@medclinic/web-ui/components/ui/table";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useStock, useStockItemMutations, useStockMove, useStockMoves } from "@/api/hooks";
import type { MoveKind, StockItem } from "@/api/types";

const KIND_TONE: Record<MoveKind, BadgeTone> = { IN: "green", OUT: "blue", COUNT: "amber" };

/** Consumables: what is on the shelf, what came in, what went out, and what is running low. */
export function StockPage() {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useStock();
  const { remove } = useStockItemMutations();
  const [search, setSearch] = React.useState("");
  const [lowOnly, setLowOnly] = React.useState(false);
  const [editing, setEditing] = React.useState<StockItem | "new" | null>(null);
  const [moving, setMoving] = React.useState<{ item: StockItem; kind: MoveKind } | null>(null);
  const [history, setHistory] = React.useState<StockItem | null>(null);
  const [deleting, setDeleting] = React.useState<StockItem | null>(null);

  const lowCount = data?.filter((i) => i.low).length ?? 0;
  const needle = search.trim().toLocaleLowerCase();
  const shown = (data ?? []).filter((i) => (!lowOnly || i.low) && (!needle || i.name.toLocaleLowerCase().includes(needle)));

  return (
    <>
      <PageHeader
        title={t("stock.title")}
        subtitle={t("stock.subtitle")}
        actions={<Button size="lg" onClick={() => setEditing("new")}><Plus /> {t("stock.new")}</Button>}
      />
      {isPending ? (
        <Spinner />
      ) : error ? (
        <ErrorState error={error} onRetry={() => void refetch()} />
      ) : (
        <>
          {data.length > 0 && (
            <div className="mb-4 flex flex-wrap items-center gap-3">
              <div className="relative w-full max-w-sm">
                <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
                <Input className="pl-9" value={search} placeholder={t("stock.search")} aria-label={t("stock.search")} onChange={(e) => setSearch(e.target.value)} />
              </div>
              <label className="flex cursor-pointer items-center gap-2 text-sm">
                <input type="checkbox" className="size-4 accent-primary" checked={lowOnly} onChange={(e) => setLowOnly(e.target.checked)} />
                {t("stock.lowOnly")}
                {lowCount > 0 && <Badge tone="red">{lowCount}</Badge>}
              </label>
            </div>
          )}
          <Card>
            {shown.length === 0 ? (
              <EmptyState text={data.length === 0 ? t("stock.empty") : t("stock.nothingFound")} />
            ) : (
              <ul className="divide-y divide-border">
                {shown.map((i) => (
                  <li key={i.id} className={cn("flex flex-wrap items-center gap-3 px-5 py-3", !i.active && "opacity-60")}>
                    <div className="flex size-10 shrink-0 items-center justify-center rounded-full bg-accent-warm">
                      <Package className="size-5" aria-hidden />
                    </div>
                    <div className="min-w-0 flex-1">
                      <div className="font-medium">
                        {i.name}
                        {!i.active && <Badge tone="gray" className="ml-2">{t("catalog.inactive")}</Badge>}
                        {i.low && <Badge tone="red" className="ml-2">{t("stock.low")}</Badge>}
                      </div>
                      {i.minQty > 0 && <div className="text-sm text-muted-foreground">{t("stock.minShort", { qty: formatAmount(i.minQty), unit: i.unit })}</div>}
                    </div>
                    <div className={cn("min-w-24 text-right text-lg font-semibold tabular-nums", i.low && "text-red-700")}>
                      {formatAmount(i.balance)} <span className="text-sm font-normal text-muted-foreground">{i.unit}</span>
                    </div>
                    <div className="flex items-center gap-1">
                      <Button size="sm" variant="secondary" disabled={!i.active} onClick={() => setMoving({ item: i, kind: "IN" })}>
                        <ArrowDownToLine /> {t("stock.kind.IN")}
                      </Button>
                      <Button size="sm" variant="secondary" disabled={!i.active || i.balance === 0} onClick={() => setMoving({ item: i, kind: "OUT" })}>
                        <ArrowUpFromLine /> {t("stock.kind.OUT")}
                      </Button>
                      <Button size="icon" variant="ghost" aria-label={t("stock.count")} title={t("stock.count")} onClick={() => setMoving({ item: i, kind: "COUNT" })}>
                        <ClipboardCheck />
                      </Button>
                      <Button size="icon" variant="ghost" aria-label={t("stock.history")} title={t("stock.history")} onClick={() => setHistory(i)}>
                        <History />
                      </Button>
                      <Button size="icon" variant="ghost" aria-label={t("common.edit")} onClick={() => setEditing(i)}>
                        <Pencil />
                      </Button>
                      <Button size="icon" variant="ghost" aria-label={t("common.delete")} onClick={() => setDeleting(i)}>
                        <Trash2 />
                      </Button>
                    </div>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </>
      )}
      {editing && <ItemDialog item={editing === "new" ? undefined : editing} onClose={() => setEditing(null)} />}
      {moving && <MoveDialog item={moving.item} kind={moving.kind} onClose={() => setMoving(null)} />}
      {history && <HistoryDialog item={history} onClose={() => setHistory(null)} />}
      <ConfirmDialog
        open={deleting !== null}
        onOpenChange={(o) => !o && setDeleting(null)}
        title={deleting ? t("stock.confirmDelete", { name: deleting.name }) : ""}
        description={t("stock.deleteHint")}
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

function ItemDialog({ item, onClose }: { item?: StockItem; onClose: () => void }) {
  const { t } = useTranslation();
  const { save } = useStockItemMutations();
  const [name, setName] = React.useState(item?.name ?? "");
  const [unit, setUnit] = React.useState(item?.unit ?? "");
  const [minQty, setMinQty] = React.useState<number | null>(item?.minQty ?? null);
  const [active, setActive] = React.useState(item?.active ?? true);
  const server = fieldErrors(t, save.error);
  const units = t("stock.unitPresets").split(",");

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{item ? t("stock.edit") : t("stock.new")}</DialogTitle>
        <form
          className="mt-5 space-y-5"
          onSubmit={(e) => {
            e.preventDefault();
            save.mutate(
              { id: item?.id, body: { name, unit, minQty: minQty ?? 0, active, version: item?.version } },
              { onSuccess: () => { toast.success(t("common.saved")); onClose(); } },
            );
          }}
        >
          <Field label={t("stock.name")} error={server.name} hint={t("stock.nameHint")}>
            <Input autoFocus value={name} maxLength={200} onChange={(e) => setName(e.target.value)} />
          </Field>
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label={t("stock.unit")} error={server.unit}>
              <Input value={unit} maxLength={20} list="stock-units" onChange={(e) => setUnit(e.target.value)} />
            </Field>
            <Field label={t("stock.minQty")} optional error={server.minQty} hint={t("stock.minHint")}>
              <MoneyInput value={minQty} onValueChange={setMinQty} suffix={unit.trim() || undefined} />
            </Field>
          </div>
          <datalist id="stock-units">{units.map((u) => <option key={u} value={u} />)}</datalist>
          {item && (
            <label className="flex cursor-pointer items-center gap-3 text-sm">
              <input type="checkbox" className="size-4 accent-primary" checked={active} onChange={(e) => setActive(e.target.checked)} />
              {t("stock.activeLabel")}
            </label>
          )}
          <FormError error={save.error} />
          <DialogFooter>
            <Button type="button" variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={!name.trim() || !unit.trim()}>{t("common.save")}</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function MoveDialog({ item, kind, onClose }: { item: StockItem; kind: MoveKind; onClose: () => void }) {
  const { t } = useTranslation();
  const move = useStockMove();
  const [qty, setQty] = React.useState<number | null>(null);
  const [price, setPrice] = React.useState<number | null>(null);
  const [note, setNote] = React.useState("");
  const server = fieldErrors(t, move.error);
  const after = qty === null ? null : kind === "IN" ? item.balance + qty : kind === "OUT" ? item.balance - qty : qty;
  const noteRequired = kind !== "IN";
  const valid = qty !== null && (kind === "COUNT" || qty > 0) && (after ?? 0) >= 0 && (!noteRequired || note.trim() !== "");

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t(`stock.moveTitle.${kind}`, { name: item.name })}</DialogTitle>
        <p className="mt-1 text-sm text-muted-foreground">
          {t("stock.nowOnShelf")}: <span className="font-semibold text-foreground">{formatAmount(item.balance)} {item.unit}</span>
        </p>
        <form
          className="mt-5 space-y-5"
          onSubmit={(e) => {
            e.preventDefault();
            if (!valid) return;
            move.mutate(
              { id: item.id, body: { kind, qty: qty ?? 0, unitPrice: kind === "IN" ? price ?? undefined : undefined, note: note.trim() || undefined } },
              { onSuccess: () => { toast.success(t("common.saved")); onClose(); } },
            );
          }}
        >
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label={t(`stock.qtyLabel.${kind}`)} error={server.qty}>
              <MoneyInput autoFocus value={qty} onValueChange={setQty} suffix={item.unit} />
            </Field>
            {kind === "IN" && (
              <Field label={t("stock.unitPrice")} optional error={server.unitPrice}>
                <MoneyInput value={price} onValueChange={setPrice} suffix={t("common.sum")} />
              </Field>
            )}
          </div>
          <Field label={t(`stock.noteLabel.${kind}`)} optional={!noteRequired} error={server.note} hint={t(`stock.noteHint.${kind}`)}>
            <Input value={note} maxLength={300} onChange={(e) => setNote(e.target.value)} />
          </Field>
          {after !== null && (
            <p className={cn("text-sm", after < 0 ? "font-medium text-red-700" : "text-muted-foreground")}>
              {after < 0 ? t("stock.notEnoughHint", { balance: formatAmount(item.balance), unit: item.unit }) : t("stock.after", { qty: formatAmount(after), unit: item.unit })}
            </p>
          )}
          <FormError error={move.error} />
          <DialogFooter>
            <Button type="button" variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
            <Button type="submit" disabled={!valid}>{t("common.save")}</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function HistoryDialog({ item, onClose }: { item: StockItem; onClose: () => void }) {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useStockMoves(item.id);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-3xl">
        <DialogTitle>{t("stock.historyOf", { name: item.name })}</DialogTitle>
        <div className="mt-4 max-h-[60vh] overflow-auto">
          {isPending ? (
            <Spinner />
          ) : error ? (
            <ErrorState error={error} onRetry={() => void refetch()} />
          ) : data.length === 0 ? (
            <EmptyState text={t("stock.noMoves")} />
          ) : (
            <Table>
              <thead>
                <Tr>
                  <Th>{t("stock.when")}</Th>
                  <Th>{t("stock.what")}</Th>
                  <Th className="text-right">{t("stock.qty")}</Th>
                  <Th className="text-right">{t("stock.balance")}</Th>
                  <Th>{t("stock.note")}</Th>
                  <Th>{t("stock.by")}</Th>
                </Tr>
              </thead>
              <tbody>
                {data.map((m) => (
                  <Tr key={m.id}>
                    <Td className="whitespace-nowrap">{formatDateTime(m.createdAt)}</Td>
                    <Td><Badge tone={KIND_TONE[m.kind]}>{t(`stock.kind.${m.kind}`)}</Badge></Td>
                    <Td className="text-right tabular-nums">{signed(m.kind, m.qty)}</Td>
                    <Td className="text-right tabular-nums">{formatAmount(m.balanceAfter)}</Td>
                    <Td>
                      {m.note}
                      {m.unitPrice != null && <div className="text-xs text-muted-foreground">{t("stock.priceEach", { price: formatAmount(m.unitPrice) })}</div>}
                    </Td>
                    <Td className="whitespace-nowrap">{m.byName}</Td>
                  </Tr>
                ))}
              </tbody>
            </Table>
          )}
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.close")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/** In is +, out is −, a count shows the difference it made. */
function signed(kind: MoveKind, qty: number): string {
  const delta = kind === "OUT" ? -qty : qty;
  return (delta > 0 ? "+" : delta < 0 ? "−" : "") + formatAmount(Math.abs(delta));
}
