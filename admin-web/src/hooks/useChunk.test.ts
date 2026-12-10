import { renderHook, waitFor } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { useChunk } from "./useChunk";

describe("a separately downloaded part", () => {
  it("is handed over once it has arrived", async () => {
    const load = () => Promise.resolve("chart");
    const { result } = renderHook(() => useChunk(load));
    expect(result.current).toBeNull();
    await waitFor(() => expect(result.current).toBe("chart"));
  });

  it("reports a failed download instead of waiting for ever", async () => {
    const load = () => Promise.reject(new Error("offline"));
    const { result } = renderHook(() => useChunk(load));
    await waitFor(() => expect(result.current).toBe("failed"));
  });
});
