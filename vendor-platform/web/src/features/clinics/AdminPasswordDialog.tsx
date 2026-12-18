import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { useAdminPasswordResets, useCancelAdminPassword, useSetAdminPassword } from "@/api/hooks";
import type { AdminPasswordReset, Branch } from "@/api/types";
import { ErrorState, FormError, Spinner } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { Table, Td, Tr } from "@medclinic/web-ui/components/ui/table";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";

/** What the vendor sees: waiting for the server, taken by it, or its answer. */
export function adminPasswordStatus(r: AdminPasswordReset): { key: string; tone: "blue" | "green" | "red" | "gray" } {
  if (r.state === "CANCELLED") return { key: "CANCELLED", tone: "gray" };
  if (r.state === "FINISHED") return { key: r.outcome ?? "APPLIED", tone: r.outcome === "APPLIED" ? "green" : "red" };
  return { key: r.state, tone: "blue" };
}

/**
 * The clinic owner forgot the Admin password: the vendor types a new one, and the branch's server sets it with its
 * next heartbeat (about a minute while it is online). The owner is not asked to change it.
 */
export function AdminPasswordDialog({ branch, open, onOpenChange }: { branch: Branch; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const history = useAdminPasswordResets(branch.id, open);
  const save = useSetAdminPassword(branch.id);
  const cancel = useCancelAdminPassword(branch.id);
  const [login, setLogin] = React.useState("admin");
  const [password, setPassword] = React.useState("");
  const server = fieldErrors(t, save.error);

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent wide>
        <DialogTitle>{t("adminPassword.title", { branch: `${branch.name} (${branch.code})` })}</DialogTitle>
        <DialogDescription>{t("adminPassword.hint")}</DialogDescription>
        <form
          className="mt-5 grid gap-4 sm:grid-cols-[1fr_1fr_auto] sm:items-end"
          onSubmit={(e) => {
            e.preventDefault();
            save.mutate(
              { login, password },
              {
                onSuccess: () => {
                  setPassword("");
                  toast.success(t("adminPassword.sent"));
                },
              },
            );
          }}
        >
          <Field label={t("adminPassword.login")} error={server.login}>
            <Input value={login} autoComplete="off" onChange={(e) => setLogin(e.target.value)} />
          </Field>
          {/* Shown as typed: the vendor reads it out to the owner. */}
          <Field label={t("adminPassword.password")} error={server.password}>
            <Input value={password} autoFocus autoComplete="off" spellCheck={false} onChange={(e) => setPassword(e.target.value)} />
          </Field>
          <Button type="submit" loading={save.isPending} disabled={!login.trim() || password.length < 4}>
            {t("adminPassword.send")}
          </Button>
        </form>
        {Object.keys(server).length === 0 && <FormError error={save.error} />}

        <h3 className="mt-6 mb-2 text-sm font-semibold">{t("adminPassword.history")}</h3>
        {history.isPending ? (
          <Spinner className="py-4" />
        ) : history.error ? (
          <ErrorState error={history.error} />
        ) : history.data.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("adminPassword.empty")}</p>
        ) : (
          <Table>
            <tbody>
              {history.data.map((r) => {
                const status = adminPasswordStatus(r);
                return (
                  <Tr key={r.id}>
                    <Td className="font-mono text-sm">{r.login}</Td>
                    <Td>
                      <Badge tone={status.tone}>{t(`adminPassword.status.${status.key}`)}</Badge>
                    </Td>
                    <Td className="text-xs text-muted-foreground">
                      {formatDateTime(r.createdAt)}
                      {r.finishedAt && ` → ${formatDateTime(r.finishedAt)}`}
                    </Td>
                    <Td className="text-right">
                      {(r.state === "WAITING" || r.state === "DELIVERED") && (
                        <Button size="sm" variant="ghost" loading={cancel.isPending && cancel.variables === r.id} onClick={() => cancel.mutate(r.id)}>
                          {t("common.cancel")}
                        </Button>
                      )}
                    </Td>
                  </Tr>
                );
              })}
            </tbody>
          </Table>
        )}
      </DialogContent>
    </Dialog>
  );
}
