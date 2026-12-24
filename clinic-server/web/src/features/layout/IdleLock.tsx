import { Lock } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { FormError } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { useLogin, useLogout } from "@/api/hooks";
import type { Me } from "@/api/types";

/**
 * Owner (2026-12-24): the screen does not lock after idle minutes any more; a person who signed in with their password
 * stays signed in until they sign out (or the session's 12/14-hour limits end it). The lock screen only shows if the
 * server reports this session as locked: the same person unlocks with their password, anyone else signs out first.
 */
export function IdleLock({ me }: { me: Me }) {
  const [unlocked, setUnlocked] = React.useState(false);
  return me.locked && !unlocked ? <LockScreen me={me} onUnlocked={() => setUnlocked(true)} /> : null;
}

function LockScreen({ me, onUnlocked }: { me: Me; onUnlocked: () => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const login = useLogin();
  const logout = useLogout();
  const [password, setPassword] = React.useState("");

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-background/95 p-4 backdrop-blur-md" role="dialog" aria-modal="true">
      <form
        className="w-full max-w-sm rounded-xl border border-border bg-surface p-8 text-center shadow-xl"
        onSubmit={(e) => {
          e.preventDefault();
          login.mutate({ login: me.login, password }, { onSuccess: () => { setPassword(""); onUnlocked(); } });
        }}
      >
        <div className="mx-auto mb-4 flex size-14 items-center justify-center rounded-full bg-primary/12 text-primary">
          <Lock className="size-7" aria-hidden />
        </div>
        <h2 className="text-xl font-semibold">{t("lock.title")}</h2>
        <p className="mt-1 text-sm text-muted-foreground">{me.fullName}</p>
        <p className="mt-4 text-sm text-muted-foreground">{t("lock.hint")}</p>
        <Input type="password" autoFocus className="mt-3 h-12 text-base" aria-label={t("auth.password")} value={password} onChange={(e) => setPassword(e.target.value)} />
        <FormError error={login.error} />
        <Button type="submit" size="lg" className="mt-4 w-full" loading={login.isPending} disabled={!password}>
          {t("lock.unlock")}
        </Button>
        <Button variant="link" className="mt-3" onClick={() => logout.mutate(undefined, { onSettled: () => navigate("/login", { replace: true }) })}>
          {t("lock.notYou")}
        </Button>
      </form>
    </div>
  );
}
