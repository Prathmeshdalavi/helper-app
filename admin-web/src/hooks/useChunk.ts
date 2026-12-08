import { useEffect, useState } from "react";

/**
 * A component that is downloaded separately. Used instead of lazy() where it would sit inside another
 * loading boundary: React holds back a second Suspense reveal for about half a second.
 * Returns null while loading and "failed" if the download did not work.
 */
export function useChunk<T>(load: () => Promise<T>): T | "failed" | null {
  const [chunk, setChunk] = useState<{ value: T | "failed" } | null>(null);
  useEffect(() => {
    let wanted = true;
    load().then(
      (value) => wanted && setChunk({ value }),
      () => wanted && setChunk({ value: "failed" }),
    );
    return () => {
      wanted = false;
    };
  }, [load]);
  return chunk?.value ?? null;
}
