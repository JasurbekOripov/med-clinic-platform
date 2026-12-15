import { KeyRound } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { useClinicAccess, useSetClinicPassword } from "@/api/hooks";
import type { AccountAccess, BranchAccess, Clinic, ClinicAccount } from "@/api/types";
import { ErrorState, FormError, Spinner } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge, type BadgeTone } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card, CardHeader, CardTitle } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { Table, Td, Th, Tr } from "@medclinic/web-ui/components/ui/table";
import { usePermissions } from "@/features/auth/permissions";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";

/** Same minimums as the server (ClinicAccount); the server stays the authority. */
const ACCOUNTS: { account: ClinicAccount; minLength: number }[] = [
  { account: "OWNER", minLength: 4 },
  { account: "VENDOR_SUPPORT", minLength: 8 },
];

const COMMAND_TONE: Record<AccountAccess["state"], BadgeTone> = { PENDING: "amber", DONE: "green", SUPERSEDED: "gray", EXPIRED: "red" };
const BRANCH_TONE: Record<BranchAccess["state"], BadgeTone> = {
  APPLIED: "green",
  REJECTED: "red",
  WAITING: "amber",
  NO_SERVER: "gray",
  NOT_DELIVERED: "red",
};

/** Owner (clinic Admin) and vendor superadmin passwords, set from here and delivered to every clinic server. */
export function ClinicAccessPanel({ clinic }: { clinic: Clinic }) {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const { data, isPending, error, refetch } = useClinicAccess(clinic.id);
  const [editing, setEditing] = React.useState<(typeof ACCOUNTS)[number] | null>(null);
  const canManage = can("CLINIC_ACCESS_MANAGE") && clinic.status !== "ARCHIVED";

  if (isPending) return <Spinner />;
  if (error) return <ErrorState error={error} onRetry={() => void refetch()} />;

  return (
    <div className="grid gap-4">
      {ACCOUNTS.map((a) => {
        const latest = data.find((v) => v.account === a.account);
        return (
          <Card key={a.account}>
            <CardHeader>
              <div className="min-w-0">
                <CardTitle>{t(`clinicAccess.account.${a.account}`)}</CardTitle>
                <p className="mt-1 max-w-2xl text-sm text-muted-foreground">{t(`clinicAccess.hint.${a.account}`)}</p>
              </div>
              {canManage && (
                <Button onClick={() => setEditing(a)}>
                  <KeyRound /> {t("clinicAccess.setPassword")}
                </Button>
              )}
            </CardHeader>
            {latest ? <LatestChange view={latest} /> : <p className="px-5 py-4 text-sm text-muted-foreground">{t("clinicAccess.never")}</p>}
          </Card>
        );
      })}
      {editing && (
        <SetPasswordDialog clinicId={clinic.id} account={editing.account} minLength={editing.minLength} onClose={() => setEditing(null)} />
      )}
    </div>
  );
}

function LatestChange({ view }: { view: AccountAccess }) {
  const { t } = useTranslation();
  return (
    <>
      <div className="flex flex-wrap items-center gap-3 px-5 py-4 text-sm">
        <Badge tone={COMMAND_TONE[view.state]}>{t(`clinicAccess.state.${view.state}`)}</Badge>
        <span className="text-muted-foreground">
          {t("clinicAccess.setAt")}: {formatDateTime(view.issuedAt)}
          {view.state === "PENDING" && ` · ${t("clinicAccess.expiresAt")}: ${formatDateTime(view.expiresAt)}`}
        </span>
      </div>
      {view.branches.length > 0 && (
        <Table>
          <thead>
            <tr>
              <Th>{t("clinicAccess.branch")}</Th>
              <Th>{t("common.status")}</Th>
              <Th>{t("clinicAccess.reportedAt")}</Th>
            </tr>
          </thead>
          <tbody>
            {view.branches.map((b) => (
              <Tr key={b.branchId}>
                <Td>
                  <div className="font-medium">{b.branchName}</div>
                  <div className="font-mono text-xs text-muted-foreground">{b.branchCode}</div>
                </Td>
                <Td>
                  <Badge tone={BRANCH_TONE[b.state]}>{t(`clinicAccess.branchState.${b.state}`)}</Badge>
                  {b.state === "APPLIED" && b.login && (
                    <div className="mt-1 text-xs text-muted-foreground">
                      {t("clinicAccess.login")}: <span className="font-mono">{b.login}</span>
                    </div>
                  )}
                  {b.state === "REJECTED" && b.code && (
                    <div className="mt-1 text-xs text-danger">{t(`clinicAccess.reject.${b.code}`, { defaultValue: b.code })}</div>
                  )}
                </Td>
                <Td>{b.reportedAt ? formatDateTime(b.reportedAt) : "—"}</Td>
              </Tr>
            ))}
          </tbody>
        </Table>
      )}
    </>
  );
}

function SetPasswordDialog({
  clinicId,
  account,
  minLength,
  onClose,
}: {
  clinicId: string;
  account: ClinicAccount;
  minLength: number;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const save = useSetClinicPassword(clinicId);
  const [password, setPassword] = React.useState("");
  const [repeat, setRepeat] = React.useState("");
  const [submitted, setSubmitted] = React.useState(false);
  const server = fieldErrors(t, save.error);
  const mismatch = submitted && repeat !== password ? t("clinicAccess.mismatch") : undefined;

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("clinicAccess.dialogTitle", { account: t(`clinicAccess.account.${account}`) })}</DialogTitle>
        <DialogDescription>{t("clinicAccess.dialogHint")}</DialogDescription>
        <form
          className="mt-5 grid gap-4"
          onSubmit={(e) => {
            e.preventDefault();
            setSubmitted(true);
            if (password !== repeat) return;
            save.mutate(
              { account, password },
              {
                onSuccess: () => {
                  toast.success(t("clinicAccess.sent"));
                  onClose();
                },
              },
            );
          }}
        >
          <Field label={t("clinicAccess.newPassword")} hint={t("errors.validation.password_policy", { min: minLength })} error={server.password}>
            <Input type="password" autoFocus autoComplete="new-password" maxLength={72} value={password} onChange={(e) => setPassword(e.target.value)} />
          </Field>
          <Field label={t("clinicAccess.repeatPassword")} error={mismatch}>
            <Input type="password" autoComplete="new-password" maxLength={72} value={repeat} onChange={(e) => setRepeat(e.target.value)} />
          </Field>
          {Object.keys(server).length === 0 && <FormError error={save.error} />}
          <DialogFooter>
            <Button variant="secondary" onClick={onClose}>
              {t("common.cancel")}
            </Button>
            <Button type="submit" loading={save.isPending} disabled={password.length === 0}>
              {t("clinicAccess.setPassword")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
