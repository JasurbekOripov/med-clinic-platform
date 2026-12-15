import { useForm } from "react-hook-form";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { FormError } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { useSetStaffPassword } from "@/api/hooks";
import type { Staff } from "@/api/types";
import { PASSWORD_MIN } from "./StaffDialog";

interface Values {
  password: string;
  passwordRepeat: string;
}

/** A staff member forgot their password: the Admin types a new one and tells them (no forced change). */
export function SetPasswordDialog({ staff, onClose }: { staff: Staff | null; onClose: () => void }) {
  const { t } = useTranslation();
  const save = useSetStaffPassword();
  const { register, handleSubmit, reset, formState } = useForm<Values>({ defaultValues: { password: "", passwordRepeat: "" } });
  const server = fieldErrors(t, save.error);

  const close = () => {
    reset();
    save.reset();
    onClose();
  };

  return (
    <Dialog open={staff !== null} onOpenChange={(o) => !o && close()}>
      <DialogContent>
        <DialogTitle>{staff && t("staff.newPasswordFor", { name: staff.fullName })}</DialogTitle>
        <DialogDescription>{t("staff.newPasswordHint")}</DialogDescription>
        <form
          className="mt-5 grid gap-4"
          onSubmit={handleSubmit((v) => {
            if (!staff) return;
            save.mutate(
              { id: staff.id, version: staff.version, password: v.password },
              {
                onSuccess: () => {
                  toast.success(t("staff.passwordSaved", { name: staff.fullName }));
                  close();
                },
              },
            );
          })}
        >
          <div className="text-sm text-muted-foreground">
            {t("staff.login")}: <span className="font-mono">{staff?.login}</span>
          </div>
          <Field
            label={t("auth.password")}
            hint={t("staff.passwordHint", { min: PASSWORD_MIN })}
            error={server.password ?? (formState.errors.password && t("errors.validation.password_policy", { min: PASSWORD_MIN }))}
          >
            <Input type="password" autoFocus autoComplete="new-password" {...register("password", { required: true, minLength: PASSWORD_MIN })} />
          </Field>
          <Field label={t("staff.passwordRepeat")} error={formState.errors.passwordRepeat && t("auth.passwordsDontMatch")}>
            <Input type="password" autoComplete="new-password" {...register("passwordRepeat", { validate: (value, all) => value === all.password })} />
          </Field>
          {Object.keys(server).length === 0 && <FormError error={save.error} />}
          <DialogFooter>
            <Button variant="secondary" onClick={close}>
              {t("common.cancel")}
            </Button>
            <Button type="submit" loading={save.isPending}>
              {t("common.save")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
