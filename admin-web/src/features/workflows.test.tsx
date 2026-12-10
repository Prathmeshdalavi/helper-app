import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it } from "vitest";
import { Guard } from "@/app/router";
import { MoveActions } from "@/features/bookings/BookingPage";
import { EmergencyContacts } from "@/features/safety/SafetyPage";
import { RecordTable } from "@/components/RecordTable";
import { WorkerMoney } from "@/features/helpers/WorkerForms";
import { PayoutActions } from "@/features/payments/FinancePage";
import { OffersPage } from "@/features/offers/OffersPage";
import { PricingPage } from "@/features/pricing/PricingPage";
import { VersionActions } from "@/features/settings/VersionActions";
import { readable } from "@/features/settings/api";
import { narrow } from "@/features/settings/ScopePicker";
import { boundaryProblem } from "@/features/zones/boundary";
import { renderApp, signedInAs } from "@/test/render";
import { fakeServer } from "@/test/server";

let server: ReturnType<typeof fakeServer>;
afterEach(() => server?.restore());

describe("role based access", () => {
  it("refuses a page the role has no permission for", () => {
    signedInAs("SUPPORT", ["support:read"]);
    renderApp(
      <Guard permission="finance:read">
        <p>secret figures</p>
      </Guard>,
    );
    expect(screen.getByText("Your role cannot open this page.")).toBeInTheDocument();
    expect(screen.queryByText("secret figures")).not.toBeInTheDocument();
  });
});

describe("payout approval", () => {
  const row = { id: "p1", code: "HC-1", amount: 100, status: "processing", approvedBy: null };

  it("is not offered to whoever created the payout", () => {
    signedInAs("FINANCE", ["finance:write"], "maker");
    renderApp(<PayoutActions row={{ ...row, createdBy: "maker" }} />);
    expect(screen.getByText("Needs another administrator")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
  });

  it("needs a confirmation from a second administrator", async () => {
    signedInAs("FINANCE", ["finance:write"], "checker");
    server = fakeServer(() => ({ data: null }));
    renderApp(<PayoutActions row={{ ...row, createdBy: "maker" }} />);
    await userEvent.click(screen.getByRole("button", { name: "Approve" }));
    expect(server.calls).toHaveLength(0);
    await userEvent.click(await screen.findByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(server.calls[0]).toMatchObject({ method: "POST", url: "/admin/payouts/p1/approve" }));
  });

  it("shows nothing to a viewer", () => {
    signedInAs("AUDITOR", ["finance:read"]);
    renderApp(<PayoutActions row={{ ...row, createdBy: "maker" }} />);
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });
});

describe("configuration maker-checker", () => {
  const setting = { canPropose: true, canApprove: true, needsSecondApprover: true, needsAppsReady: false };
  const version = { id: "v1", state: "PENDING_APPROVAL" as const, changedBy: "maker" };

  it("does not let the proposer approve", () => {
    signedInAs("FINANCE", [], "maker");
    renderApp(<VersionActions setting={setting} version={version} />);
    expect(screen.getByText("Needs another administrator")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Withdraw" })).toBeInTheDocument();
  });

  it("offers approve and reject to someone else", () => {
    signedInAs("FINANCE", [], "checker");
    renderApp(<VersionActions setting={setting} version={version} />);
    expect(screen.getByRole("button", { name: "Approve" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Reject" })).toBeInTheDocument();
  });

  it("offers a draft only submit and withdraw", () => {
    signedInAs("FINANCE", [], "maker");
    renderApp(<VersionActions setting={setting} version={{ ...version, state: "DRAFT" }} />);
    expect(screen.getByRole("button", { name: "Submit" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Approve" })).not.toBeInTheDocument();
  });
});

describe("money operations", () => {
  it("sends an Idempotency-Key and reuses it when the same payout is retried", async () => {
    signedInAs("FINANCE", ["finance:write"]);
    let attempt = 0;
    server = fakeServer(() => (++attempt === 1 ? { status: 500 } : { data: {} }));
    renderApp(<WorkerMoney expertId="w1" />);
    await userEvent.click(screen.getByRole("button", { name: "Create payout" }));
    await userEvent.type(await screen.findByLabelText("Amount (₹)"), "250");
    const submit = () =>
      userEvent.click(screen.getAllByRole("button", { name: "Create payout" }).at(-1)!);
    await submit();
    await waitFor(() => expect(server.calls).toHaveLength(1));
    await waitFor(() => expect(screen.getByLabelText("Amount (₹)")).not.toBeDisabled());
    await submit();
    await waitFor(() => expect(server.calls).toHaveLength(2));
    const [first, second] = server.calls.map((c) => c.headers["Idempotency-Key"]);
    expect(first).toMatch(/^[0-9a-f-]{36}$/);
    expect(second).toBe(first);
  });
});

describe("exports and lists", () => {
  const catalogue = {
    bookings: { columns: ["code", "status"], filters: ["status"], searchable: true, dateFilter: false, defaultSort: "-createdAt" },
  };
  const page = { items: [{ id: "1", code: "HC1", status: "COMPLETED" }], page: 0, size: 20, total: 45, totalPages: 3 };

  it("asks the server for the next page and for a search", async () => {
    signedInAs("OPERATIONS", ["bookings:read"]);
    server = fakeServer((call) => ({ data: call.url === "/admin/records" ? catalogue : page }));
    renderApp(<RecordTable name="bookings" />);
    expect(await screen.findByText("HC1")).toBeInTheDocument();
    expect(screen.getByText("45 records")).toBeInTheDocument();
    await userEvent.click(screen.getByTitle("2").querySelector("a")!);
    await waitFor(() => expect(server.calls.at(-1)!.params).toMatchObject({ page: 1, size: 20 }));
    await userEvent.type(screen.getByRole("searchbox", { name: "Search" }), "HC9{Enter}");
    await waitFor(() => expect(server.calls.at(-1)!.params).toMatchObject({ page: 0, q: "HC9" }));
  });

  it("warns when the server cut the export short", async () => {
    signedInAs("OPERATIONS", ["bookings:read"]);
    URL.createObjectURL = () => "blob:x";
    URL.revokeObjectURL = () => undefined;
    server = fakeServer((call) => {
      if (call.url === "/admin/records") return { data: catalogue };
      if (call.params.format) {
        return {
          raw: new Blob(["a,b"]),
          headers: { "content-disposition": 'attachment; filename="bookings.csv"', "x-truncated": "true" },
        };
      }
      return { data: page };
    });
    renderApp(<RecordTable name="bookings" />);
    await userEvent.click(await screen.findByRole("button", { name: /Export/ }));
    await userEvent.click(await screen.findByText("CSV"));
    expect(await screen.findByText(/bookings\.csv was cut at the row limit/)).toBeInTheDocument();
    expect(server.calls.at(-1)!.params).toMatchObject({ format: "csv" });
  });

  it("says so when the role has no such list", async () => {
    signedInAs("MARKETING", []);
    server = fakeServer(() => ({ data: {} }));
    renderApp(<RecordTable name="bookings" />);
    expect(await screen.findByText("Your role cannot read these records.")).toBeInTheDocument();
  });
});

describe("pricing configuration", () => {
  it("shows the server's figures and calculates none itself", async () => {
    signedInAs("MARKETING", ["pricing:read"]);
    // Deliberately inconsistent figures: the page must show them as sent.
    const figures = { customerTotalPaise: 99999, servicePricePaise: 100, taxMode: "EXCLUSIVE", payModel: "LEVEL_RATE", level: "SEED" };
    server = fakeServer((call) => {
      if (call.url === "/admin/pricing/preview") return { data: { current: figures, proposed: figures, warnings: ["Below minimum"] } };
      if (call.url === "/admin/records/categories") return { data: { items: [{ title: "Cleaning" }] } };
      if (call.url === "/admin/records/extra-services") return { data: { items: [] } };
      return { data: [] };
    });
    renderApp(<PricingPage />);
    await userEvent.click(screen.getByLabelText("Service"));
    await userEvent.click(await screen.findByTitle("Cleaning"));
    await userEvent.click(screen.getByRole("button", { name: "Calculate preview" }));
    expect(await screen.findAllByText("₹999.99")).toHaveLength(2);
    expect(screen.getByText("Below minimum")).toBeInTheDocument();
    expect(server.calls.find((c) => c.url === "/admin/pricing/preview")!.body).toMatchObject({
      serviceTitle: "Cleaning",
      kind: "INSTANT",
      minutes: 60,
      changes: {},
    });
  });

  it("keeps one value per kind of scope", () => {
    expect(narrow({ city: "Pune", level: "SEED" }, "zoneId", "z1")).toEqual({ zoneId: "z1", level: "SEED" });
    expect(narrow({ service: "Cleaning" }, "category", "Cooking")).toEqual({ category: "Cooking" });
    expect(narrow({ city: "Pune" }, "city", undefined)).toEqual({});
  });

  it("shows paise and basis points in words people read", () => {
    expect(readable("pricing.platform-fee-paise", "1000")).toBe("1000 paise (₹10.00)");
    expect(readable("pricing.service-tax-bp", "500")).toBe("500 (5%)");
    expect(readable("pricing.model", null)).toBe("Not set");
  });

  it("checks a boundary before sending it", () => {
    expect(boundaryProblem("")).toBeNull();
    expect(boundaryProblem('{"type":"Polygon","coordinates":[]}')).toBeNull();
    expect(boundaryProblem('{"type":"Point","coordinates":[1,2]}')).toMatch(/Polygon/);
    expect(boundaryProblem("{nope")).toMatch(/JSON/);
  });
});

describe("emergency contacts", () => {
  it("are fetched only when asked for", async () => {
    signedInAs("SUPPORT", ["safety:write"]);
    server = fakeServer(() => ({
      data: {
        subject: "expert",
        name: "Asha",
        phone: "+919800000001",
        contacts: [{ id: "c1", name: "Ravi", phone: "+919800000002", relation: "Brother" }],
      },
    }));
    renderApp(<EmergencyContacts eventId="e1" />);
    expect(server.calls).toHaveLength(0);
    await userEvent.click(screen.getByRole("button", { name: "Emergency contacts" }));
    expect(await screen.findByText("Ravi")).toBeInTheDocument();
    expect(server.calls[0]).toMatchObject({ method: "GET", url: "/admin/safety-events/e1/emergency-contacts" });
  });
});

describe("moving a booking", () => {
  it("offers only what the booking status allows", () => {
    signedInAs("OPERATIONS", ["bookings:write"]);
    renderApp(<MoveActions id="b1" status="ARRIVED" />);
    expect(screen.getByRole("button", { name: "Reassign worker" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reschedule" })).not.toBeInTheDocument();
  });
});

describe("coupons shown in the customer app", () => {
  const coupon = {
    code: "SPRING", percent: 10, flat: null, maxDiscount: 50, minService: 0, firstBookingOnly: false,
    perUserLimit: 1, totalLimit: null, endsAt: null, active: true, advertised: false,
  };
  const catalogue = {
    coupons: { columns: ["code", "active", "advertised"], filters: [], searchable: false, dateFilter: false, defaultSort: "code" },
  };

  it("is off for a coupon until it is chosen, and the choice is sent", async () => {
    signedInAs("OPERATIONS", ["coupons:read", "coupons:write"]);
    server = fakeServer((call) => ({
      data:
        call.method === "PUT" ? null
        : call.url === "/admin/records" ? catalogue
        : { items: [coupon], page: 0, size: 20, total: 1, totalPages: 1 },
    }));
    renderApp(<OffersPage />);
    expect(await screen.findByText("SPRING")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Edit" }));
    const box = await screen.findByLabelText("Show in the Customer App");
    expect(box).not.toBeChecked();
    await userEvent.click(box);
    await userEvent.click(screen.getAllByRole("button", { name: "Save" }).at(-1)!);
    await waitFor(() => expect(server.calls.some((c) => c.method === "PUT")).toBe(true));
    const put = server.calls.find((c) => c.method === "PUT")!;
    expect(put).toMatchObject({ url: "/admin/coupons", body: { code: "SPRING", advertised: true, active: true } });
  });
});
