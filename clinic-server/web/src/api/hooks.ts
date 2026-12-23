import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ApiError, http, query, readCookie } from "@medclinic/web-ui/api/client";
import { safeStorage as storage } from "@medclinic/web-ui/lib/storage";
import type {
  AdjustmentKind,
  Agent,
  AgentRequest,
  AuditEntry,
  BackupStatus,
  CollectionVisit,
  Conclusion,
  ConclusionTemplate,
  CreateVisitRequest,
  Dashboard,
  Debt,
  DiscountType,
  DiscountTypeRequest,
  Doctor,
  DuplicateCandidate,
  Floor,
  ImportPreview,
  ImportResult,
  LabPricesRequest,
  LabResult,
  LabSection,
  LabSectionRequest,
  LabTemplate,
  LabTemplateRequest,
  LabTubeType,
  LabTubeTypeRequest,
  LabWorkItem,
  LicenseStatus,
  Me,
  OperatingRoom,
  Operation,
  OperationRequest,
  Page,
  Patient,
  PatientRequest,
  PayKind,
  PayRule,
  Payment,
  PaymentMethod,
  Payroll,
  PermissionGroup,
  PhysioState,
  Prescription,
  PrintSettings,
  PublicSettings,
  Queue,
  QueueRequest,
  RecentPrescription,
  Refund,
  Report,
  Role,
  RowValue,
  SampleLabel,
  ServiceDepartment,
  ServiceGroup,
  ServiceGroupRequest,
  ServiceItem,
  ServiceRequest,
  Settings,
  SettingsRequest,
  SetupStatus,
  Shift,
  ShiftSummary,
  Staff,
  StaffRef,
  StaffRequest,
  Stay,
  StockItem,
  StockItemRequest,
  StockMove,
  StockMoveRequest,
  TelegramLink,
  TelegramStatus,
  Ticket,
  TicketSlip,
  UnpaidVisit,
  VisitListItem,
  VisitSearch,
  VendorLink,
  Visit,
  Ward,
  WardBoard,
} from "./types";

export const keys = {
  me: ["me"] as const,
  setup: ["setup"] as const,
  license: ["license"] as const,
  publicSettings: ["settings", "public"] as const,
  settings: ["settings", "full"] as const,
  staff: (params: object) => ["staff", params] as const,
  roles: ["roles"] as const,
  permissions: ["permissions"] as const,
  vendorLink: ["vendor-link"] as const,
  audit: (params: object) => ["audit", params] as const,
  patients: (params: object) => ["patients", params] as const,
  visitSearch: (params: object) => ["visits", "search", params] as const,
  patient: (id: string) => ["patient", id] as const,
  serviceGroups: ["catalog", "groups"] as const,
  serviceDepartments: ["catalog", "departments"] as const,
  services: ["catalog", "services"] as const,
  doctors: ["catalog", "doctors"] as const,
  discounts: ["catalog", "discounts"] as const,
  agents: ["agents"] as const,
  stock: ["stock"] as const,
  stockMoves: (itemId: string) => ["stock", "moves", itemId] as const,
  patientVisits: (patientId: string) => ["visits", "patient", patientId] as const,
  unpaid: (page: number) => ["cashier", "unpaid", page] as const,
  printSettings: ["settings", "print"] as const,
  queues: ["queues"] as const,
  conclusions: (patientId: string) => ["conclusions", patientId] as const,
  conclusionTemplates: ["conclusion-templates"] as const,
  labTemplates: ["lab", "templates"] as const,
  labSections: ["lab", "sections"] as const,
  labTubes: ["lab", "tubes"] as const,
  tickets: (queueId: string) => ["queues", "tickets", queueId] as const,
};

/** Multipart upload with the CSRF header (file inputs). */
export async function upload<T>(method: "POST" | "PUT", path: string, file: File): Promise<T> {
  if (!readCookie("XSRF-TOKEN")) await fetch("/api/v1/auth/csrf", { credentials: "same-origin" });
  const form = new FormData();
  form.append("file", file);
  const response = await fetch(path, {
    method,
    body: form,
    credentials: "same-origin",
    headers: { "X-XSRF-TOKEN": readCookie("XSRF-TOKEN") ?? "", Accept: "application/json" },
  });
  if (!response.ok) {
    const body = (await response.json().catch(() => ({}))) as { code?: string; params?: Record<string, unknown>; fieldErrors?: [] };
    throw new ApiError(response.status, body.code ?? `http.${response.status}`, body.params ?? {}, body.fieldErrors ?? []);
  }
  const text = await response.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

function useInvalidate() {
  const qc = useQueryClient();
  return (...prefixes: readonly unknown[][]) => Promise.all(prefixes.map((queryKey) => qc.invalidateQueries({ queryKey })));
}

// ---------- setup, license, public settings (work before login) ----------

export function useSetupStatus() {
  return useQuery({ queryKey: keys.setup, queryFn: () => http.get<SetupStatus>("/api/v1/setup/status"), staleTime: 5_000 });
}

export function usePair() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (body: { vendorUrl: string; code: string }) => http.post<SetupStatus>("/api/v1/setup/pair", body),
    onSuccess: () => invalidate(["setup"], ["license"], ["settings"]),
  });
}

export function useCreateFirstAdmin() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (body: { fullName: string; login: string; password: string; vendorSupportPassword: string | null }) =>
      http.post<SetupStatus>("/api/v1/setup/admin", body),
    onSuccess: () => invalidate(["setup"]),
  });
}

/** Polled every minute so a renewal (or an expiry) shows up without reloading the page. */
export function useLicense() {
  return useQuery({ queryKey: keys.license, queryFn: () => http.get<LicenseStatus>("/api/v1/license/status"), refetchInterval: 60_000 });
}

export function usePublicSettings() {
  return useQuery({ queryKey: keys.publicSettings, queryFn: () => http.get<PublicSettings>("/api/v1/settings/public"), staleTime: 60_000 });
}

export function useLicenseUpload() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (file: File) => upload<LicenseStatus>("POST", "/api/v1/license/upload", file),
    onSuccess: () => invalidate(["license"], ["vendor-link"]),
  });
}

export function useLicenseSync() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: () => http.post<LicenseStatus>("/api/v1/license/sync"),
    onSettled: () => invalidate(["license"], ["vendor-link"]),
  });
}

export function useVendorLink(enabled: boolean) {
  return useQuery({ queryKey: keys.vendorLink, queryFn: () => http.get<VendorLink>("/api/v1/license/vendor-link"), enabled });
}

// ---------- auth ----------

export function useMe() {
  return useQuery({
    queryKey: keys.me,
    queryFn: async (): Promise<Me | null> => {
      try {
        return await http.get<Me>("/api/v1/auth/me");
      } catch (e) {
        if (e instanceof ApiError && e.isUnauthorized) return null;
        throw e;
      }
    },
    staleTime: 60_000,
    retry: false,
  });
}

export function useLogin() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: { login: string; password: string }) => http.post<Me>("/api/v1/auth/login", body),
    onSuccess: (me) => {
      // A different person may sign in on the same PC: never show the previous user's cached data.
      qc.clear();
      qc.setQueryData(keys.me, me);
      // A sign-in starts a new, unlocked session (this is also how the lock screen unlocks).
      screenLockMarker.clear();
    },
  });
}

export function useLogout() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: () => http.post<void>("/api/v1/auth/logout"),
    // Only once the server ended the session: if sign-out failed, a reload must still show the lock screen.
    onSuccess: () => screenLockMarker.clear(),
    onSettled: () => {
      qc.clear();
      qc.setQueryData(keys.me, null);
    },
  });
}

/**
 * This browser remembers who locked the screen until they sign in again. The server's lock is what protects the data;
 * this only covers a lock request that has not reached the server yet (network drop, server restarting) when the page
 * is reloaded: the console then starts on the lock screen and sends the lock again.
 */
const SCREEN_LOCK_KEY = "clinic.screenLockedBy";
export const screenLockMarker = {
  get: (): string | null => storage.get(SCREEN_LOCK_KEY),
  set: (staffId: string): void => storage.set(SCREEN_LOCK_KEY, staffId),
  clear: (): void => storage.remove(SCREEN_LOCK_KEY),
};

/** Idle lock: the server refuses this session's data requests until the user signs in again. Retried until it lands. */
export function useLockScreen() {
  return useMutation({
    mutationFn: () => http.post<void>("/api/v1/auth/lock"),
    retry: 5,
    retryDelay: (attempt) => Math.min(1_000 * 2 ** attempt, 30_000),
  });
}

export function useChangePassword() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: { currentPassword: string; newPassword: string }) => http.post<Me>("/api/v1/auth/password", body),
    onSuccess: (me) => qc.setQueryData(keys.me, me),
  });
}

// ---------- staff & roles ----------

export function useStaff(params: { q?: string; roleId?: string; includeInactive: boolean; page: number }) {
  return useQuery({
    queryKey: keys.staff(params),
    queryFn: () => http.get<Page<Staff>>(`/api/v1/staff${query({ ...params, size: 50 })}`),
    placeholderData: keepPreviousData,
  });
}

export function useSaveStaff() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: StaffRequest }): Promise<Staff> =>
      id ? http.put<Staff>(`/api/v1/staff/${id}`, body) : http.post<Staff>("/api/v1/staff", body),
    onSuccess: () => invalidate(["staff"], ["roles"]),
  });
}

export function useStaffAction() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, action, version }: { id: string; action: "activate" | "deactivate" | "delete"; version: number }): Promise<Staff | undefined> =>
      action === "delete" ? http.delete(`/api/v1/staff/${id}?version=${version}`).then(() => undefined) : http.post<Staff>(`/api/v1/staff/${id}/${action}`, { version }),
    onSuccess: () => invalidate(["staff"], ["roles"]),
  });
}

/** The Admin types the new password for someone who forgot theirs (no generated password, no forced change). */
export function useSetStaffPassword() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, version, password }: { id: string; version: number; password: string }) =>
      http.post<Staff>(`/api/v1/staff/${id}/reset-password`, { version, password }),
    onSuccess: () => invalidate(["staff"]),
  });
}

export function useSignatureUpload() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, file }: { id: string; file: File | null }) =>
      file ? upload<void>("PUT", `/api/v1/staff/${id}/signature`, file) : http.delete(`/api/v1/staff/${id}/signature`),
    onSuccess: () => invalidate(["staff"]),
  });
}

export function useRoles(enabled = true) {
  return useQuery({ queryKey: keys.roles, queryFn: () => http.get<Role[]>("/api/v1/roles"), enabled });
}

export function usePermissionCatalog() {
  return useQuery({ queryKey: keys.permissions, queryFn: () => http.get<PermissionGroup[]>("/api/v1/permissions"), staleTime: Infinity });
}

export function useSaveRole() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: { name: string | null; permissions: string[]; version?: number } }) =>
      id ? http.put<Role>(`/api/v1/roles/${id}`, body) : http.post<Role>("/api/v1/roles", body),
    onSuccess: () => invalidate(["roles"]),
  });
}

export function useDeleteRole() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => http.delete(`/api/v1/roles/${id}${query({ version })}`),
    onSuccess: () => invalidate(["roles"]),
  });
}

// ---------- settings ----------

export function useSettings() {
  return useQuery({ queryKey: keys.settings, queryFn: () => http.get<Settings>("/api/v1/settings") });
}

export function useSaveSettings() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (body: SettingsRequest) => http.put<Settings>("/api/v1/settings", body),
    onSuccess: () => invalidate(["settings"]),
  });
}

export function useLogoUpload() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (file: File | null) => (file ? upload<void>("PUT", "/api/v1/settings/logo", file) : http.delete("/api/v1/settings/logo")),
    onSuccess: () => invalidate(["settings"]),
  });
}

// ---------- import ----------

export function useImportPreview() {
  return useMutation({ mutationFn: (file: File) => upload<ImportPreview>("POST", "/api/v1/imports/STAFF/preview", file) });
}

export function useImportCommit() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (batchId: string) => http.post<ImportResult>(`/api/v1/imports/${batchId}/commit`),
    onSuccess: () => invalidate(["staff"], ["roles"]),
  });
}

// ---------- audit ----------

export function useAudit(params: { action?: string; entityType?: string; page: number }) {
  return useQuery({
    queryKey: keys.audit(params),
    queryFn: () => http.get<Page<AuditEntry>>(`/api/v1/audit${query({ ...params, size: 50 })}`),
    placeholderData: keepPreviousData,
  });
}

// ---------- patients ----------

/** [registeredFrom]/[registeredTo]: only patients registered on those days (Tashkent), both included. */
export function usePatients(params: { q?: string; page: number; registeredFrom?: string; registeredTo?: string }, enabled = true) {
  return useQuery({
    enabled,
    queryKey: keys.patients(params),
    queryFn: () => http.get<Page<Patient>>(`/api/v1/patients${query({ ...params, size: 30 })}`),
    placeholderData: keepPreviousData,
  });
}

/** Reception's visit list with filters; only for staff who may see unpaid visits (the server checks). */
export function useVisitSearch(params: VisitSearch, enabled: boolean) {
  return useQuery({
    queryKey: keys.visitSearch(params),
    queryFn: () => http.get<Page<VisitListItem>>(`/api/v1/visits/search${query({ ...params, size: 30 })}`),
    placeholderData: keepPreviousData,
    enabled,
  });
}

export function usePatient(id: string) {
  return useQuery({ queryKey: keys.patient(id), queryFn: () => http.get<Patient>(`/api/v1/patients/${id}`) });
}

export function useSavePatient() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: PatientRequest }) =>
      id ? http.put<Patient>(`/api/v1/patients/${id}`, body) : http.post<Patient>("/api/v1/patients", body),
    onSuccess: (p) => invalidate(["patients"], ["patient", p.id]),
  });
}

export function useDeletePatient() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => http.delete(`/api/v1/patients/${id}${query({ version })}`),
    onSuccess: () => invalidate(["patients"]),
  });
}

/** Live duplicate check while the form is filled in (only once enough is typed to be meaningful). */
export function useDuplicateCheck(body: Partial<PatientRequest>, excludeId: string | undefined, enabled: boolean) {
  return useQuery({
    queryKey: ["patients", "duplicates", body, excludeId],
    queryFn: () => http.post<DuplicateCandidate[]>(`/api/v1/patients/duplicates${query({ excludeId })}`, body),
    enabled,
    staleTime: 10_000,
  });
}

/** Candidates attached to a 409 `patient.possible_duplicate` response. */
export function duplicateCandidates(error: unknown): DuplicateCandidate[] {
  return error instanceof ApiError && error.code === "patient.possible_duplicate"
    ? ((error.body.candidates as DuplicateCandidate[] | undefined) ?? [])
    : [];
}

// ---------- price list (catalog) ----------

export function useServiceGroups() {
  return useQuery({ queryKey: keys.serviceGroups, queryFn: () => http.get<ServiceGroup[]>("/api/v1/catalog/groups") });
}

/** The Admin's own price list departments (Laboratoriya and Konsultatsiyalar are built in, not listed). */
export function useServiceDepartments(enabled = true) {
  return useQuery({ queryKey: keys.serviceDepartments, queryFn: () => http.get<ServiceDepartment[]>("/api/v1/catalog/departments"), enabled });
}

export function useServices() {
  return useQuery({ queryKey: keys.services, queryFn: () => http.get<ServiceItem[]>("/api/v1/catalog/services") });
}

export function useDoctors() {
  return useQuery({ queryKey: keys.doctors, queryFn: () => http.get<Doctor[]>("/api/v1/catalog/doctors") });
}

export function useDiscountTypes() {
  return useQuery({ queryKey: keys.discounts, queryFn: () => http.get<DiscountType[]>("/api/v1/catalog/discounts") });
}

/** Create/update/delete for one reference list; every change refreshes the queries under [prefix]. */
function useCatalogMutation<B, R>(path: string, prefix: string = "catalog", alsoPrefix?: string) {
  const invalidate = useInvalidate();
  const refresh = () => invalidate([prefix], ...(alsoPrefix ? [[alsoPrefix]] : []));
  const save = useMutation({
    mutationFn: ({ id, body }: { id?: string; body: B }) => (id ? http.put<R>(`${path}/${id}`, body) : http.post<R>(path, body)),
    onSuccess: refresh,
  });
  const remove = useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => http.delete(`${path}/${id}${query({ version })}`),
    onSuccess: refresh,
  });
  return { save, remove };
}

export const useServiceGroupMutations = () => useCatalogMutation<ServiceGroupRequest, ServiceGroup>("/api/v1/catalog/groups");
export const useServiceDepartmentMutations = () =>
  useCatalogMutation<{ name: string; sortOrder: number; version?: number }, ServiceDepartment>("/api/v1/catalog/departments");
export const useServiceMutations = () => useCatalogMutation<ServiceRequest, ServiceItem>("/api/v1/catalog/services");
export const useDiscountMutations = () => useCatalogMutation<DiscountTypeRequest, DiscountType>("/api/v1/catalog/discounts");

// ---------- referral agents ----------

export function useAgents() {
  return useQuery({ queryKey: keys.agents, queryFn: () => http.get<Agent[]>("/api/v1/agents") });
}

export const useAgentMutations = () => useCatalogMutation<AgentRequest, Agent>("/api/v1/agents", "agents");

// ---------- stock (consumables) ----------

export function useStock() {
  return useQuery({ queryKey: keys.stock, queryFn: () => http.get<StockItem[]>("/api/v1/stock") });
}

export function useStockMoves(itemId: string) {
  return useQuery({ queryKey: keys.stockMoves(itemId), queryFn: () => http.get<StockMove[]>(`/api/v1/stock/${itemId}/moves`) });
}

export const useStockItemMutations = () => useCatalogMutation<StockItemRequest, StockItem>("/api/v1/stock", "stock");

export function useStockMove() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: StockMoveRequest }) => http.post<StockItem>(`/api/v1/stock/${id}/moves`, body),
    onSuccess: () => invalidate(["stock"]),
  });
}

// ---------- visits ----------

export function usePatientVisits(patientId: string) {
  return useQuery({
    queryKey: keys.patientVisits(patientId),
    queryFn: () => http.get<Visit[]>(`/api/v1/visits${query({ patientId })}`),
    // Payments happen at another desk: keep the reception's view fresh without manual reloads.
    refetchInterval: 20_000,
  });
}

/** Every visit change can move money state: refresh visits and the cashier's list together. */
function useVisitMutation<V>(fn: (vars: V) => Promise<Visit>) {
  const invalidate = useInvalidate();
  return useMutation({ mutationFn: fn, onSuccess: () => invalidate(["visits"], ["cashier"]) });
}

export const useCreateVisit = () => useVisitMutation((body: CreateVisitRequest) => http.post<Visit>("/api/v1/visits", body));

export const useAddVisitService = () =>
  useVisitMutation(({ id, ...body }: { id: string; serviceId: string; doctorId?: string; version: number }) =>
    http.post<Visit>(`/api/v1/visits/${id}/services`, body),
  );

export const useCancelVisitService = () =>
  useVisitMutation(({ id, itemId, ...body }: { id: string; itemId: string; reason: string; version: number }) =>
    http.post<Visit>(`/api/v1/visits/${id}/services/${itemId}/cancel`, body),
  );

export const useUpdateVisit = () =>
  useVisitMutation(({ id, ...body }: { id: string; discountTypeId?: string; agentId?: string; version: number }) =>
    http.put<Visit>(`/api/v1/visits/${id}`, body),
  );

export const useAllowUnpaid = () =>
  useVisitMutation(({ id, ...body }: { id: string; itemIds: string[]; reason: string; version: number }) =>
    http.post<Visit>(`/api/v1/visits/${id}/allow`, body),
  );

// ---------- cashier ----------

export function useUnpaidVisits(page: number) {
  return useQuery({
    queryKey: keys.unpaid(page),
    queryFn: () => http.get<Page<UnpaidVisit>>(`/api/v1/cashier/unpaid${query({ page })}`),
    placeholderData: keepPreviousData,
    refetchInterval: 10_000,
  });
}

export function usePay() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (body: { visitId: string; itemIds: string[]; method?: PaymentMethod; parts?: { method: PaymentMethod; amount: number }[]; amount: number }) =>
      http.post<Payment>("/api/v1/cashier/payments", body),
    // A rejected payment (amount changed, already paid) also means the screen is stale. Not awaited: the caller gets
    // the payment immediately, even though the refreshed list no longer contains the paid visit.
    onSettled: () => {
      void invalidate(["cashier"], ["visits"]);
    },
  });
}

export function useVisitPayments(visitId: string | undefined) {
  return useQuery({
    queryKey: ["cashier", "payments", visitId],
    queryFn: () => http.get<Payment[]>(`/api/v1/cashier/payments${query({ visitId })}`),
    enabled: Boolean(visitId),
  });
}

export function usePrintSettings() {
  return useQuery({ queryKey: keys.printSettings, queryFn: () => http.get<PrintSettings>("/api/v1/settings/print"), staleTime: 5 * 60_000 });
}

// ---------- queues ----------

export function useQueues() {
  return useQuery({ queryKey: keys.queues, queryFn: () => http.get<Queue[]>("/api/v1/queues") });
}

export const useQueueMutations = () => useCatalogMutation<QueueRequest, Queue>("/api/v1/queues", "queues");

export function useQueueTickets(queueId: string | undefined) {
  return useQuery({
    queryKey: keys.tickets(queueId ?? ""),
    queryFn: () => http.get<Ticket[]>(`/api/v1/queues/${queueId}/tickets`),
    enabled: Boolean(queueId),
    // New paid patients appear without reloading the page.
    refetchInterval: 15_000,
  });
}

export function useTicketDone() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, done, version }: { id: string; done: boolean; version: number }) =>
      http.post<void>(`/api/v1/queues/tickets/${id}/done`, { done, version }),
    onSettled: () => invalidate(["queues", "tickets"]),
  });
}

// ---------- conclusions ----------

export function usePatientConclusions(patientId: string, enabled: boolean) {
  return useQuery({
    queryKey: keys.conclusions(patientId),
    queryFn: () => http.get<Conclusion[]>(`/api/v1/conclusions${query({ patientId })}`),
    enabled,
  });
}

export function useSaveConclusion() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, ...body }: { id?: string; visitItemId?: string; title: string; body: string; prescriptions: Prescription[]; version?: number }) =>
      id ? http.put<Conclusion>(`/api/v1/conclusions/${id}`, body) : http.post<Conclusion>("/api/v1/conclusions", body),
    onSuccess: () => invalidate(["conclusions"]),
  });
}

/** The doctor's own earlier medicines matching [q], to fill a prescription line (debounce [q] in the caller). */
export function useRecentPrescriptions(q: string) {
  return useQuery({
    queryKey: ["conclusions", "prescriptions", q] as const,
    queryFn: () => http.get<RecentPrescription[]>(`/api/v1/conclusions/prescriptions${query({ q })}`),
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });
}

export function useAddConclusionNote() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, text }: { id: string; text: string }) => http.post<Conclusion>(`/api/v1/conclusions/${id}/notes`, { text }),
    onSuccess: () => invalidate(["conclusions"]),
  });
}

export function useConclusionTemplates() {
  return useQuery({ queryKey: keys.conclusionTemplates, queryFn: () => http.get<ConclusionTemplate[]>("/api/v1/conclusions/templates") });
}

export const useConclusionTemplateMutations = () =>
  useCatalogMutation<{ name: string; body: string; version?: number }, ConclusionTemplate>("/api/v1/conclusions/templates", "conclusion-templates");

/** Queue numbers of a visit (every room, paid or not), printed on the registration check. */
export function useVisitSlips(visitId: string) {
  return useQuery({ queryKey: ["visits", visitId, "slips"], queryFn: () => http.get<TicketSlip[]>(`/api/v1/queues/visits/${visitId}/slips`) });
}

/** Records the reprint on the server (audited) and returns the payment to print as a copy. */
export function useReprint() {
  return useMutation({ mutationFn: (id: string) => http.post<Payment>(`/api/v1/cashier/payments/${id}/reprint`) });
}

/** The Admin's correction of a payment's method; shift totals and reports follow. */
export function useChangePaymentMethod() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, ...body }: { id: string; from: PaymentMethod; to: PaymentMethod; reason: string }) =>
      http.post<Payment>(`/api/v1/cashier/payments/${id}/method`, body),
    onSuccess: () => invalidate(["cashier"]),
  });
}

// ---------- laboratory ----------

export function useLabTemplates() {
  return useQuery({ queryKey: keys.labTemplates, queryFn: () => http.get<LabTemplate[]>("/api/v1/lab/templates") });
}

// A priced form keeps its services in step, so the price list (Reception's categories) changes with it.
export const useLabTemplateMutations = () => useCatalogMutation<LabTemplateRequest, LabTemplate>("/api/v1/lab/templates", "lab", "catalog");

/** The lab prices a form: one price for the whole form or a price per row or heading. */
export function useLabPrices() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: ({ id, body }: { id: string; body: LabPricesRequest }) => http.put<LabTemplate>(`/api/v1/lab/templates/${id}/prices`, body),
    onSuccess: () => invalidate(["lab"], ["catalog"]),
  });
}

export function useLabSections() {
  return useQuery({ queryKey: keys.labSections, queryFn: () => http.get<LabSection[]>("/api/v1/lab/sections") });
}

// A section is also a category of the price list.
export const useLabSectionMutations = () => useCatalogMutation<LabSectionRequest, LabSection>("/api/v1/lab/sections", "lab", "catalog");

export function useLabTubes() {
  return useQuery({ queryKey: keys.labTubes, queryFn: () => http.get<LabTubeType[]>("/api/v1/lab/tubes") });
}

export const useLabTubeMutations = () => useCatalogMutation<LabTubeTypeRequest, LabTubeType>("/api/v1/lab/tubes", "lab");

/** The collection point: patients still to give samples, by tube. Refreshes by itself like the work list. */
export function useCollection() {
  return useQuery({ queryKey: ["lab", "collection"], queryFn: () => http.get<CollectionVisit[]>("/api/v1/lab/collection"), refetchInterval: 15_000 });
}

export function useCollectionActions() {
  const invalidate = useInvalidate();
  const done = () => invalidate(["lab"]);
  return {
    collect: useMutation({ mutationFn: (resultIds: string[]) => http.post<CollectionVisit[]>("/api/v1/lab/collection", { resultIds }), onSuccess: done }),
    undo: useMutation({ mutationFn: (resultIds: string[]) => http.post<CollectionVisit[]>("/api/v1/lab/collection/undo", { resultIds }), onSuccess: done }),
    /** Tube labels; the first print gives the numbers, so the work list refreshes to show them. */
    labels: useMutation({ mutationFn: (resultIds: string[]) => http.post<SampleLabel[]>("/api/v1/lab/collection/labels", { resultIds }), onSuccess: done }),
  };
}

export function useLabWork() {
  return useQuery({ queryKey: ["lab", "work"], queryFn: () => http.get<LabWorkItem[]>("/api/v1/lab/work"), refetchInterval: 15_000 });
}

/** The lab's history: everything that arrived on [date] (yyyy-MM-dd, Tashkent), every result of one patient, or a scanned label. */
export function useLabHistory(params: { date?: string; patientId?: string; sampleNo?: number }, enabled = true) {
  return useQuery({
    queryKey: ["lab", "history", params.date ?? null, params.patientId ?? null, params.sampleNo ?? null],
    enabled,
    queryFn: () => http.get<LabWorkItem[]>(`/api/v1/lab/history${query(params)}`),
    placeholderData: keepPreviousData,
  });
}

/** One result; [state] previews the norms for another physiological state before it is saved. */
export function useLabResult(id: string, state?: PhysioState, customState?: string) {
  return useQuery({
    queryKey: ["lab", "result", id, state ?? null, customState ?? null],
    queryFn: () => http.get<LabResult>(`/api/v1/lab/results/${id}${query({ state, customState })}`),
    placeholderData: keepPreviousData,
  });
}

export function usePatientLabResults(patientId: string, enabled: boolean) {
  return useQuery({
    queryKey: ["lab", "patient", patientId],
    queryFn: () => http.get<LabResult[]>(`/api/v1/lab/results${query({ patientId })}`),
    enabled,
  });
}

type ResultBody = { state: PhysioState; customState?: string; values: Record<string, RowValue>; comment?: string; reason?: string; version: number };

export function useLabResultActions() {
  const invalidate = useInvalidate();
  const done = () => invalidate(["lab"]);
  return {
    save: useMutation({ mutationFn: ({ id, ...b }: ResultBody & { id: string }) => http.put<LabResult>(`/api/v1/lab/results/${id}`, b), onSuccess: done }),
    ready: useMutation({ mutationFn: ({ id, version }: { id: string; version: number }) => http.post<LabResult>(`/api/v1/lab/results/${id}/ready`, { version }), onSuccess: done }),
    correct: useMutation({ mutationFn: ({ id, ...b }: ResultBody & { id: string }) => http.post<LabResult>(`/api/v1/lab/results/${id}/correct`, b), onSuccess: done }),
    /** The lab will not do this analysis; the reason is required and shown. */
    cancel: useMutation({
      mutationFn: ({ id, ...b }: { id: string; reason: string; version: number }) => http.post<LabResult>(`/api/v1/lab/results/${id}/cancel`, b),
      onSuccess: done,
    }),
    /** The sample cannot be used: back to "sample to take", with the reason for whoever takes the new one. */
    retake: useMutation({
      mutationFn: ({ id, ...b }: { id: string; reason: string; version: number }) => http.post<LabResult>(`/api/v1/lab/results/${id}/retake`, b),
      onSuccess: done,
    }),
  };
}

// ---------- cashier shifts, expenses, refunds, debts ----------

export function useCurrentShift() {
  return useQuery({
    queryKey: ["cashier", "shift"],
    queryFn: async () => (await http.get<Shift | undefined>("/api/v1/cashier/shifts/current")) ?? null,
    refetchInterval: 30_000,
  });
}

export function useShiftActions() {
  const invalidate = useInvalidate();
  const done = () => invalidate(["cashier"], ["visits"]);
  return {
    open: useMutation({ mutationFn: (openingCash: number | null) => http.post<Shift>("/api/v1/cashier/shifts", { openingCash }), onSuccess: done }),
    close: useMutation({
      mutationFn: ({ id, ...b }: { id: string; countedCash: number | null; note?: string; version: number }) => http.post<Shift>(`/api/v1/cashier/shifts/${id}/close`, b),
      onSuccess: done,
    }),
    expense: useMutation({
      mutationFn: (b: { recipientStaffId?: string; recipientName?: string; amount: number | null; comment: string }) =>
        http.post<Shift>("/api/v1/cashier/shifts/current/expenses", b),
      onSuccess: done,
    }),
    payOut: useMutation({
      mutationFn: ({ id, version }: { id: string; version: number }) => http.post<Refund>(`/api/v1/cashier/refunds/${id}/pay-out`, { version }),
      onSuccess: done,
    }),
  };
}

export function useExpenseRecipients() {
  return useQuery({ queryKey: ["cashier", "recipients"], queryFn: () => http.get<Doctor[]>("/api/v1/cashier/expense-recipients"), staleTime: 60_000 });
}

export function usePendingRefunds(enabled: boolean) {
  return useQuery({ queryKey: ["cashier", "refunds"], queryFn: () => http.get<Refund[]>("/api/v1/cashier/refunds/pending"), enabled, refetchInterval: 15_000 });
}

export function useApproveRefund() {
  const invalidate = useInvalidate();
  return useMutation({
    mutationFn: (b: { visitItemId: string; reason: string }) => http.post<Refund>("/api/v1/cashier/refunds", b),
    onSuccess: () => invalidate(["cashier"], ["visits"]),
  });
}

export function useDebts() {
  return useQuery({ queryKey: ["cashier", "debts"], queryFn: () => http.get<Debt[]>("/api/v1/cashier/debts") });
}

export function useShifts(from: string, to: string) {
  return useQuery({ queryKey: ["cashier", "shifts", from, to], queryFn: () => http.get<ShiftSummary[]>(`/api/v1/cashier/shifts${query({ from, to })}`) });
}

export async function fetchShift(id: string): Promise<Shift> {
  return http.get<Shift>(`/api/v1/cashier/shifts/${id}`);
}

// ---------- backups ----------

export function useBackups() {
  const client = useQueryClient();
  return useQuery({
    queryKey: ["backups"],
    queryFn: async () => {
      const status = await http.get<BackupStatus>("/api/v1/backups");
      // Keep the warning banner in step with the page as soon as a backup finishes.
      client.setQueryData(["backups", "health"], { stale: status.stale });
      return status;
    },
    // While a backup runs, follow it closely.
    refetchInterval: (q) => (q.state.data?.running ? 2_000 : 60_000),
  });
}

/** Admin-only warning when the last successful backup is too old (or there is none). */
export function useBackupHealth(enabled: boolean) {
  return useQuery({ queryKey: ["backups", "health"], queryFn: () => http.get<{ stale: boolean }>("/api/v1/backups/health"), enabled, refetchInterval: 10 * 60_000 });
}

export function useBackupActions() {
  const invalidate = useInvalidate();
  return {
    run: useMutation({ mutationFn: () => http.post<{ id: string }>("/api/v1/backups/run"), onSuccess: () => invalidate(["backups"]) }),
    retention: useMutation({ mutationFn: (retentionDays: number) => http.put<BackupStatus>("/api/v1/backups/settings", { retentionDays }), onSuccess: () => invalidate(["backups"]) }),
  };
}

/** The owner's recovery key: created and replaced once, shown once; checking stores nothing. */
export function useRecoveryKeyActions() {
  const invalidate = useInvalidate();
  return {
    create: useMutation({ mutationFn: () => http.post<{ recoveryKey: string }>("/api/v1/backups/key"), onSuccess: () => invalidate(["backups"]) }),
    replace: useMutation({
      mutationFn: (recoveryKey: string) => http.post<{ recoveryKey: string }>("/api/v1/backups/key/replace", { recoveryKey }),
      onSuccess: () => invalidate(["backups"]),
    }),
    check: useMutation({ mutationFn: (recoveryKey: string) => http.post<{ matches: boolean }>("/api/v1/backups/key/check", { recoveryKey }) }),
  };
}

// ---------- inpatients ----------

export function useWardBoard() {
  return useQuery({ queryKey: ["inpatient", "board"], queryFn: () => http.get<WardBoard[]>("/api/v1/inpatient/board"), refetchInterval: 30_000 });
}

export function useWards() {
  return useQuery({ queryKey: ["inpatient", "wards"], queryFn: () => http.get<Ward[]>("/api/v1/inpatient/wards") });
}

/** Floors of the inpatient department, in their order; wards carry their floor id. */
export function useFloors() {
  return useQuery({ queryKey: ["inpatient", "floors"], queryFn: () => http.get<Floor[]>("/api/v1/inpatient/floors") });
}

export function usePatientStays(patientId: string, enabled: boolean) {
  return useQuery({ queryKey: ["inpatient", "patient", patientId], queryFn: () => http.get<Stay[]>(`/api/v1/inpatient/stays${query({ patientId })}`), enabled });
}

export function useInpatientActions() {
  const invalidate = useInvalidate();
  const done = () => invalidate(["inpatient"], ["visits"], ["cashier"]);
  return {
    saveFloor: useMutation({
      mutationFn: ({ id, ...b }: { id?: string; name: string; sortOrder: number; version?: number }) =>
        id ? http.put<Floor>(`/api/v1/inpatient/floors/${id}`, b) : http.post<Floor>("/api/v1/inpatient/floors", b),
      onSuccess: done,
    }),
    deleteFloor: useMutation({
      mutationFn: ({ id, version }: { id: string; version: number }) => http.delete(`/api/v1/inpatient/floors/${id}${query({ version })}`),
      onSuccess: done,
    }),
    saveWard: useMutation({
      mutationFn: ({ id, ...b }: { id?: string; name: string; beds: number; price?: number; active: boolean; floorId?: string | null; version?: number }) =>
        id ? http.put<Ward>(`/api/v1/inpatient/wards/${id}`, b) : http.post<Ward>("/api/v1/inpatient/wards", b),
      onSuccess: done,
    }),
    admit: useMutation({
      mutationFn: (b: { patientId: string; wardId: string; bedNo: number; days: number; doctorId?: string | null }) => http.post<Stay>("/api/v1/inpatient/stays", b),
      onSuccess: done,
    }),
    /** The doctor who sent the patient in (earns the inpatient pay); null clears it. */
    setDoctor: useMutation({
      mutationFn: ({ id, ...b }: { id: string; doctorId: string | null; version: number }) => http.put<Stay>(`/api/v1/inpatient/stays/${id}/doctor`, b),
      onSuccess: done,
    }),
    addDays: useMutation({
      mutationFn: ({ id, ...b }: { id: string; days: number; version: number }) => http.post<Stay>(`/api/v1/inpatient/stays/${id}/days`, b),
      onSuccess: done,
    }),
    discharge: useMutation({
      mutationFn: ({ id, version }: { id: string; version: number }) => http.post<Stay>(`/api/v1/inpatient/stays/${id}/discharge`, { version }),
      onSuccess: done,
    }),
    note: useMutation({
      mutationFn: ({ id, ...b }: { id: string; kind: "INSTRUCTION" | "NURSE_NOTE"; text: string }) => http.post<Stay>(`/api/v1/inpatient/stays/${id}/notes`, b),
      onSuccess: done,
    }),
  };
}

// ---------- reports ----------

export function useReport(from: string, to: string) {
  return useQuery({ queryKey: ["reports", from, to], queryFn: () => http.get<Report>(`/api/v1/reports${query({ from, to })}`), placeholderData: keepPreviousData });
}

// ---------- salary ----------

/** [month] `YYYY-MM`, or undefined for the server's current month. */
export function usePayroll(month: string | undefined) {
  return useQuery({ queryKey: ["payroll", month ?? "current"], queryFn: () => http.get<Payroll>(`/api/v1/payroll${query({ month })}`), placeholderData: keepPreviousData });
}

export function usePayrollActions() {
  const invalidate = useInvalidate();
  // Pay rules are shared with the doctors' report.
  const done = () => invalidate(["payroll"], ["reports"]);
  return {
    setPay: useMutation({
      mutationFn: ({ staffId, ...body }: { staffId: string; monthly: number; shareKind?: PayKind; shareValue?: number; inpatientKind?: PayKind; inpatientValue?: number }) =>
        http.put<void>(`/api/v1/payroll/staff/${staffId}`, body),
      onSuccess: done,
    }),
    add: useMutation({
      mutationFn: (body: { staffId: string; month: string; kind: AdjustmentKind; amount: number; note?: string }) => http.post("/api/v1/payroll/adjustments", body),
      onSuccess: done,
    }),
    remove: useMutation({ mutationFn: (id: string) => http.delete(`/api/v1/payroll/adjustments/${id}`), onSuccess: done }),
  };
}

export function usePayRules() {
  return useQuery({ queryKey: ["reports", "pay-rules"], queryFn: () => http.get<PayRule[]>("/api/v1/reports/doctor-pay") });
}

export function usePayRuleActions() {
  const invalidate = useInvalidate();
  return {
    save: useMutation({
      mutationFn: ({ staffId, kind, value }: { staffId: string; kind: PayKind; value: number }) => http.put<void>(`/api/v1/reports/doctor-pay/${staffId}`, { kind, value }),
      onSuccess: () => invalidate(["reports"]),
    }),
    remove: useMutation({ mutationFn: (staffId: string) => http.delete(`/api/v1/reports/doctor-pay/${staffId}`), onSuccess: () => invalidate(["reports"]) }),
  };
}

// ---------- operations ----------

export function useOperations(from: string, to: string) {
  return useQuery({
    queryKey: ["operations", "list", from, to],
    queryFn: () => http.get<Operation[]>(`/api/v1/operations${query({ from, to })}`),
    placeholderData: keepPreviousData,
    refetchInterval: 60_000,
  });
}

export function usePatientOperations(patientId: string, enabled: boolean) {
  return useQuery({ queryKey: ["operations", "patient", patientId], queryFn: () => http.get<Operation[]>(`/api/v1/operations${query({ patientId })}`), enabled });
}

export function useOperationRooms() {
  return useQuery({ queryKey: ["operations", "rooms"], queryFn: () => http.get<OperatingRoom[]>("/api/v1/operations/rooms") });
}

export const useOperationRoomMutations = () =>
  useCatalogMutation<{ name: string; active: boolean; version?: number }, OperatingRoom>("/api/v1/operations/rooms", "operations");

export function useOperationStaff(enabled: boolean) {
  return useQuery({ queryKey: ["operations", "staff"], queryFn: () => http.get<StaffRef[]>("/api/v1/operations/staff"), enabled, staleTime: 5 * 60_000 });
}

export function useOperationActions() {
  const invalidate = useInvalidate();
  const done = () => invalidate(["operations"]);
  return {
    save: useMutation({
      mutationFn: ({ id, body }: { id?: string; body: OperationRequest }) =>
        id ? http.put<Operation>(`/api/v1/operations/${id}`, body) : http.post<Operation>("/api/v1/operations", body),
      onSuccess: done,
    }),
    complete: useMutation({
      mutationFn: ({ id, ...body }: { id: string; startedAt: string; endedAt: string; protocol: string; version: number }) =>
        http.post<Operation>(`/api/v1/operations/${id}/done`, body),
      onSuccess: done,
    }),
    protocol: useMutation({
      mutationFn: ({ id, ...body }: { id: string; protocol: string; version: number }) => http.put<Operation>(`/api/v1/operations/${id}/protocol`, body),
      onSuccess: done,
    }),
    cancel: useMutation({
      mutationFn: ({ id, ...body }: { id: string; reason: string; version: number }) => http.post<Operation>(`/api/v1/operations/${id}/cancel`, body),
      onSuccess: done,
    }),
  };
}

// ---------- Telegram report bot ----------

export function useTelegram(enabled: boolean) {
  return useQuery({ queryKey: ["reports", "telegram"], queryFn: () => http.get<TelegramStatus>("/api/v1/reports/telegram"), enabled });
}

export function useTelegramActions() {
  const invalidate = useInvalidate();
  const done = () => invalidate(["reports", "telegram"]);
  return {
    setToken: useMutation({ mutationFn: (token: string) => http.put<void>("/api/v1/reports/telegram/token", { token }), onSuccess: done }),
    removeToken: useMutation({ mutationFn: () => http.delete("/api/v1/reports/telegram/token"), onSuccess: done }),
    schedule: useMutation({ mutationFn: (body: { enabled: boolean; dailyTime: string }) => http.put<void>("/api/v1/reports/telegram/schedule", body), onSuccess: done }),
    linkCode: useMutation({ mutationFn: (language: string) => http.post<TelegramLink>("/api/v1/reports/telegram/link-code", { language }) }),
    unlink: useMutation({ mutationFn: (id: string) => http.delete(`/api/v1/reports/telegram/recipients/${id}`), onSuccess: done }),
    sendNow: useMutation({ mutationFn: () => http.post<{ sent: number }>("/api/v1/reports/telegram/send-now") }),
  };
}

export function useDashboard(enabled: boolean) {
  return useQuery({ queryKey: ["reports", "dashboard"], queryFn: () => http.get<Dashboard>("/api/v1/reports/dashboard"), enabled, refetchInterval: 60_000 });
}
