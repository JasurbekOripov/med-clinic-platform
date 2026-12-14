import { ExternalLink, Send, Trash2 } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { ErrorState, Spinner } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { errorMessage, fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { useTelegram, useTelegramActions } from "@/api/hooks";
import type { TelegramLink } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";

/**
 * Telegram reports: the Admin connects the clinic's bot and picks the daily time; everyone allowed to see reports links
 * their own Telegram with a one-time code. Only totals are sent — never patient data.
 */
export function TelegramDialog({ onClose }: { onClose: () => void }) {
  const { t, i18n } = useTranslation();
  const { can } = usePermissions();
  const admin = can("SETTINGS_MANAGE");
  const status = useTelegram(true);
  const actions = useTelegramActions();
  const [token, setToken] = React.useState("");
  const [time, setTime] = React.useState<string | null>(null);
  const [link, setLink] = React.useState<TelegramLink | null>(null);
  const fail = (e: unknown) => toast.error(errorMessage(t, e));
  const s = status.data;

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent wide className="max-w-2xl">
        <DialogTitle>{t("telegram.title")}</DialogTitle>
        <DialogDescription>{t("telegram.subtitle")}</DialogDescription>
        {status.isPending ? (
          <Spinner />
        ) : status.error ? (
          <ErrorState error={status.error} onRetry={() => void status.refetch()} />
        ) : s && (
          <div className="mt-5 space-y-6">
            {/* Bot (Admin) */}
            <section className="space-y-3">
              <div className="flex items-center gap-2">
                <h3 className="font-semibold">{t("telegram.bot")}</h3>
                {s.configured ? <Badge tone="green">@{s.botUsername}</Badge> : <Badge tone="gray">{t("telegram.notConfigured")}</Badge>}
                {s.lastError && <Badge tone="red">{t(`errors.${s.lastError}`)}</Badge>}
              </div>
              {admin && !s.configured && (
                <>
                  <p className="text-sm text-muted-foreground">{t("telegram.tokenHint")}</p>
                  <form
                    className="flex gap-2"
                    onSubmit={(e) => {
                      e.preventDefault();
                      actions.setToken.mutate(token, { onSuccess: () => { setToken(""); toast.success(t("common.saved")); } });
                    }}
                  >
                    <Input type="password" autoComplete="off" aria-label={t("telegram.token")} placeholder="123456789:AA…" value={token} onChange={(e) => setToken(e.target.value)} />
                    <Button type="submit" disabled={!token.trim() || actions.setToken.isPending}>{t("telegram.connect")}</Button>
                  </form>
                  {fieldErrors(t, actions.setToken.error).token && <p className="text-xs font-medium text-danger">{fieldErrors(t, actions.setToken.error).token}</p>}
                </>
              )}
              {admin && s.configured && (
                <div className="flex flex-wrap items-end gap-3">
                  <Field label={t("telegram.dailyTime")}>
                    <Input type="time" value={time ?? s.dailyTime.slice(0, 5)} onChange={(e) => setTime(e.target.value)} className="w-32" />
                  </Field>
                  <label className="mb-2 flex cursor-pointer items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      className="size-4 accent-primary"
                      checked={s.enabled}
                      onChange={(e) => actions.schedule.mutate({ enabled: e.target.checked, dailyTime: time ?? s.dailyTime.slice(0, 5) }, { onError: fail })}
                    />
                    {t("telegram.dailyOn")}
                  </label>
                  {time && time !== s.dailyTime.slice(0, 5) && (
                    <Button size="sm" onClick={() => actions.schedule.mutate({ enabled: s.enabled, dailyTime: time }, { onSuccess: () => { setTime(null); toast.success(t("common.saved")); }, onError: fail })}>
                      {t("common.save")}
                    </Button>
                  )}
                  <div className="ml-auto flex gap-2">
                    <Button size="sm" variant="secondary" onClick={() => actions.sendNow.mutate(undefined, { onSuccess: (r) => toast.success(t("telegram.sent", { count: r.sent })), onError: fail })}>
                      <Send /> {t("telegram.sendNow")}
                    </Button>
                    <Button size="sm" variant="ghost" className="text-danger" onClick={() => actions.removeToken.mutate(undefined, { onError: fail })}>{t("telegram.disconnect")}</Button>
                  </div>
                </div>
              )}
              {s.lastOkAt && <p className="text-xs text-muted-foreground">{t("telegram.lastOk", { at: formatDateTime(s.lastOkAt) })}</p>}
            </section>

            {/* My link */}
            {s.configured && (
              <section className="space-y-3">
                <h3 className="font-semibold">{t("telegram.myLink")}</h3>
                {link ? (
                  <div className="rounded-lg border border-border p-3 text-sm">
                    <p>{t("telegram.linkSteps")}</p>
                    <div className="mt-2 flex flex-wrap items-center gap-3">
                      <a href={link.link} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 font-medium text-primary hover:underline">
                        <ExternalLink className="size-4" /> {t("telegram.openBot", { bot: link.botUsername })}
                      </a>
                      <span className="text-muted-foreground">{t("telegram.orSend")}</span>
                      <code className="select-all rounded bg-muted px-2 py-1 font-mono">/start {link.code}</code>
                    </div>
                    <p className="mt-2 text-xs text-muted-foreground">{t("telegram.codeValid", { at: formatDateTime(link.expiresAt) })}</p>
                  </div>
                ) : (
                  <Button variant="secondary" onClick={() => actions.linkCode.mutate(i18n.language, { onSuccess: setLink, onError: fail })}>{t("telegram.link")}</Button>
                )}
              </section>
            )}

            {/* Who receives */}
            {s.recipients.length > 0 && (
              <section>
                <h3 className="mb-2 font-semibold">{t("telegram.recipients")}</h3>
                <ul className="divide-y divide-border rounded-lg border border-border">
                  {s.recipients.map((r) => (
                    <li key={r.id} className="flex items-center gap-3 px-3 py-2 text-sm">
                      <span className="flex-1 font-medium">{r.staffName}{r.mine && <span className="ml-2 text-xs text-muted-foreground">({t("telegram.you")})</span>}</span>
                      <span className="text-xs text-muted-foreground">{formatDateTime(r.linkedAt)}</span>
                      <Button size="icon" variant="ghost" aria-label={t("telegram.unlink")} onClick={() => actions.unlink.mutate(r.id, { onError: fail })}><Trash2 /></Button>
                    </li>
                  ))}
                </ul>
              </section>
            )}
            <p className="text-xs text-muted-foreground">{t("telegram.privacy")}</p>
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
}
