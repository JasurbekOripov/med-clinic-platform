import { KeyRound, Printer, RefreshCw, ShieldAlert, ShieldCheck } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { FormError } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { useRecoveryKeyActions } from "@/api/hooks";
import type { BackupStatus } from "@/api/types";
import { A4Page } from "@/features/print/Letterhead";
import { PrintPortal } from "@/features/print/PrintPortal";
import { printDocument } from "@/features/print/print";

/**
 * Backups are encrypted to the owner's recovery key. The server keeps only its public half, so even someone who takes
 * over the server cannot read them. Without a key no backup is written at all.
 */
export function RecoveryKeyCard({ status }: { status: BackupStatus }) {
  const { t } = useTranslation();
  const { create } = useRecoveryKeyActions();
  const [shown, setShown] = React.useState<string | null>(null);
  const [mode, setMode] = React.useState<"check" | "replace" | "confirmCreate" | null>(null);

  return (
    <>
      {status.keyId ? (
        <Card className="mb-5 flex flex-wrap items-center gap-4 border-emerald-200 bg-emerald-50/50 p-5">
          <ShieldCheck className="size-8 shrink-0 text-emerald-700" aria-hidden />
          <div className="min-w-0 flex-1">
            <div className="font-semibold">{t("backup.key.protected")}</div>
            <div className="text-sm text-muted-foreground">
              {t("backup.key.fingerprint")}: <span className="font-mono">{status.keyId}</span>
              {status.keyCreatedAt && <> · {formatDateTime(status.keyCreatedAt)}</>}
            </div>
          </div>
          <Button variant="secondary" onClick={() => setMode("check")}><KeyRound /> {t("backup.key.check")}</Button>
          <Button variant="ghost" onClick={() => setMode("replace")}><RefreshCw /> {t("backup.key.replace")}</Button>
        </Card>
      ) : (
        <Card className="mb-5 flex flex-wrap items-center gap-4 border-red-300 bg-red-50/60 p-5">
          <ShieldAlert className="size-8 shrink-0 text-red-700" aria-hidden />
          <div className="min-w-0 flex-1">
            <div className="font-semibold text-red-900">{t("backup.key.missing")}</div>
            <div className="text-sm text-red-900/80">{t("backup.key.missingHint")}</div>
          </div>
          <Button size="lg" onClick={() => setMode("confirmCreate")}><KeyRound /> {t("backup.key.create")}</Button>
        </Card>
      )}

      {mode === "confirmCreate" && (
        <Dialog open onOpenChange={(o) => !o && setMode(null)}>
          <DialogContent>
            <DialogTitle>{t("backup.key.create")}</DialogTitle>
            <ul className="mt-4 list-disc space-y-2 pl-5 text-sm">
              <li>{t("backup.key.rule1")}</li>
              <li>{t("backup.key.rule2")}</li>
              <li>{t("backup.key.rule3")}</li>
            </ul>
            <FormError error={create.error} />
            <DialogFooter>
              <Button variant="ghost" onClick={() => setMode(null)}>{t("common.cancel")}</Button>
              <Button
                disabled={create.isPending}
                onClick={() => create.mutate(undefined, { onSuccess: (r) => { setMode(null); setShown(r.recoveryKey); } })}
              >
                {t("backup.key.createNow")}
              </Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
      )}
      {(mode === "check" || mode === "replace") && (
        <KeyEntryDialog mode={mode} onClose={() => setMode(null)} onReplaced={(key) => { setMode(null); setShown(key); }} />
      )}
      {shown && <ShowKeyDialog recoveryKey={shown} onClose={() => setShown(null)} />}
    </>
  );
}

/** The one time the key is visible: print it (or write it down) before closing; it cannot be shown again. */
function ShowKeyDialog({ recoveryKey, onClose }: { recoveryKey: string; onClose: () => void }) {
  const { t } = useTranslation();
  const [saved, setSaved] = React.useState(false);
  const [printing, setPrinting] = React.useState(false);
  React.useEffect(() => {
    if (!printing) return;
    const done = () => setPrinting(false);
    window.addEventListener("afterprint", done, { once: true });
    // Wait one frame so the print portal has rendered the sheet.
    const frame = requestAnimationFrame(() => printDocument("a4"));
    return () => { cancelAnimationFrame(frame); window.removeEventListener("afterprint", done); };
  }, [printing]);

  return (
    <Dialog open onOpenChange={(o) => !o && saved && onClose()}>
      <DialogContent wide onEscapeKeyDown={(e) => !saved && e.preventDefault()} onPointerDownOutside={(e) => e.preventDefault()}>
        <DialogTitle>{t("backup.key.yourKey")}</DialogTitle>
        <p className="mt-2 text-sm text-red-800">{t("backup.key.onlyOnce")}</p>
        <div className="mt-4 select-all rounded-lg border-2 border-dashed border-border bg-muted/40 p-4 text-center font-mono text-lg font-semibold tracking-wide" data-testid="recovery-key">
          <KeyText recoveryKey={recoveryKey} />
        </div>
        <Button className="mt-4" variant="secondary" onClick={() => setPrinting(true)}><Printer /> {t("backup.key.print")}</Button>
        <label className="mt-4 flex cursor-pointer items-start gap-3 text-sm">
          <input type="checkbox" className="mt-0.5 size-4 accent-primary" checked={saved} onChange={(e) => setSaved(e.target.checked)} />
          {t("backup.key.savedConfirm")}
        </label>
        <DialogFooter>
          <Button disabled={!saved} onClick={onClose}>{t("common.close")}</Button>
        </DialogFooter>
        {printing && <PrintPortal><RecoveryKeySheet recoveryKey={recoveryKey} /></PrintPortal>}
      </DialogContent>
    </Dialog>
  );
}

/** Lets the key wrap only between groups, so no group of five is split across lines. */
function KeyText({ recoveryKey }: { recoveryKey: string }) {
  return (
    <>
      {recoveryKey.split("-").map((group, i) => (
        <React.Fragment key={i}>
          {i > 0 && "-"}
          {i > 0 && <wbr />}
          {group}
        </React.Fragment>
      ))}
    </>
  );
}

function RecoveryKeySheet({ recoveryKey }: { recoveryKey: string }) {
  const { t } = useTranslation();
  return (
    <A4Page>
      <h1 className="text-[18pt] font-bold">{t("backup.key.sheetTitle")}</h1>
      <p className="mt-2">{t("backup.key.sheetIntro")}</p>
      <div className="my-8 rounded border-2 border-black p-5 text-center font-mono text-[15pt] font-bold tracking-wide"><KeyText recoveryKey={recoveryKey} /></div>
      <ol className="list-decimal space-y-2 pl-6">
        <li>{t("backup.key.sheet1")}</li>
        <li>{t("backup.key.sheet2")}</li>
        <li>{t("backup.key.sheet3")}</li>
        <li>{t("backup.key.sheet4")}</li>
      </ol>
      <p className="mt-10">{t("backup.key.sheetDate", { date: formatDateTime(new Date().toISOString()) })}</p>
    </A4Page>
  );
}

function KeyEntryDialog({ mode, onClose, onReplaced }: { mode: "check" | "replace"; onClose: () => void; onReplaced: (key: string) => void }) {
  const { t } = useTranslation();
  const { check, replace } = useRecoveryKeyActions();
  const [key, setKey] = React.useState("");
  const action = mode === "check" ? check : replace;
  const server = fieldErrors(t, replace.error);

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t(`backup.key.${mode}`)}</DialogTitle>
        <p className="mt-2 text-sm text-muted-foreground">{t(`backup.key.${mode}Hint`)}</p>
        <form
          className="mt-5 space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            if (mode === "check") check.mutate(key);
            else replace.mutate(key, { onSuccess: (r) => onReplaced(r.recoveryKey) });
          }}
        >
          <Field label={t("backup.key.enter")} error={server.recoveryKey}>
            <Input
              autoFocus
              autoComplete="off"
              spellCheck={false}
              className="font-mono"
              placeholder="MCRK-XXXXX-XXXXX-…"
              value={key}
              maxLength={200}
              onChange={(e) => { setKey(e.target.value); check.reset(); }}
            />
          </Field>
          {mode === "check" && check.data && (
            <p className={check.data.matches ? "font-medium text-emerald-700" : "font-medium text-red-700"}>
              {t(check.data.matches ? "backup.key.matches" : "backup.key.noMatch")}
            </p>
          )}
          {mode === "check" && <FormError error={check.error} />}
          <DialogFooter>
            <Button type="button" variant="ghost" onClick={onClose}>{t("common.close")}</Button>
            <Button type="submit" disabled={action.isPending || key.trim().length < 20}>{t(mode === "check" ? "backup.key.checkNow" : "backup.key.replaceNow")}</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
