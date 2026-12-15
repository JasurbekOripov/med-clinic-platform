import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { IdleLock } from "./IdleLock";

const lockCalls = (calls: unknown[][]) => calls.filter(([url]) => String(url).includes("/api/v1/auth/lock")).length;

const me = {
  id: "1", login: "dilnoza", fullName: "Karimova Dilnoza", roleId: "r", roleTemplate: "RECEPTION", roleName: null,
  permissions: [], mustChangePassword: false, locked: false,
};

function renderLock(who: typeof me) {
  const client = new QueryClient();
  client.setQueryData(["settings", "public"], { name: "Shifo", hasLogo: false, idleLockMinutes: 1 });
  const router = createMemoryRouter([{ path: "/", element: <IdleLock me={who} /> }]);
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
}

describe("IdleLock", () => {
  let fetchMock: ReturnType<typeof vi.fn<(url: RequestInfo | URL, init?: RequestInit) => Promise<Response>>>;

  beforeEach(() => {
    vi.useFakeTimers();
    fetchMock = vi.fn((_url: RequestInfo | URL, _init?: RequestInit) => Promise.resolve(new Response(JSON.stringify({ name: "Shifo", hasLogo: false, idleLockMinutes: 1 }), { status: 200 })));
    vi.stubGlobal("fetch", fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it("locks after the idle time, activity postpones it, and tells the server", async () => {
    renderLock(me);

    act(() => vi.advanceTimersByTime(50_000));
    fireEvent.keyDown(window, { key: "a" });
    act(() => vi.advanceTimersByTime(50_000));
    expect(screen.queryByText("Ekran qulflangan")).toBeNull();

    act(() => vi.advanceTimersByTime(15_000));
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
    expect(screen.getByText("Karimova Dilnoza")).toBeInTheDocument();
    await vi.waitFor(() => expect(fetchMock.mock.calls.some(([url]) => String(url).includes("/api/v1/auth/lock"))).toBe(true));
  });

  it("a reload of a locked session starts on the lock screen", () => {
    renderLock({ ...me, locked: true });
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
  });

  it("keeps sending the lock when the server does not answer, and a reload before it lands starts locked", async () => {
    fetchMock.mockImplementation((url) =>
      String(url).includes("/api/v1/auth/lock")
        ? Promise.reject(new TypeError("Failed to fetch"))
        : Promise.resolve(new Response(JSON.stringify({ name: "Shifo", hasLogo: false, idleLockMinutes: 1 }), { status: 200 })),
    );
    renderLock(me);
    act(() => vi.advanceTimersByTime(61_000));
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
    await vi.waitFor(() => expect(lockCalls(fetchMock.mock.calls)).toBe(1));
    await act(() => vi.advanceTimersByTimeAsync(3_000));
    expect(lockCalls(fetchMock.mock.calls)).toBeGreaterThan(1);

    // The page is reloaded while the server still thinks the session is unlocked.
    cleanup();
    fetchMock.mockClear();
    renderLock({ ...me, locked: false });
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
    await vi.waitFor(() => expect(lockCalls(fetchMock.mock.calls)).toBeGreaterThan(0));
  });

  it("another staff member's lock in this browser does not lock this person", () => {
    window.localStorage.setItem("clinic.screenLockedBy", "someone-else");
    renderLock(me);
    expect(screen.queryByText("Ekran qulflangan")).toBeNull();
  });

  it("unlocking with the password clears what this browser remembered", async () => {
    window.localStorage.setItem("clinic.screenLockedBy", me.id);
    fetchMock.mockImplementation(() => Promise.resolve(new Response(JSON.stringify(me), { status: 200 })));
    renderLock(me);
    fireEvent.change(screen.getByLabelText("Parol"), { target: { value: "Secret-1" } });
    fireEvent.submit(screen.getByLabelText("Parol").closest("form")!);
    await vi.waitFor(() => expect(screen.queryByText("Ekran qulflangan")).toBeNull());
    expect(window.localStorage.getItem("clinic.screenLockedBy")).toBeNull();
  });
});
