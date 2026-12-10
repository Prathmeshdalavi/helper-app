import { useMutation, useQueryClient } from "@tanstack/react-query";
import { App } from "antd";
import { useRef } from "react";
import { ApiError } from "@/api/client";

/** A change on the server: success and failure messages, and the queries to refresh afterwards. */
export function useAction<V, R = unknown>(
  run: (input: V) => Promise<R>,
  options: { success?: string; invalidate?: string[]; onSuccess?: (result: R, input: V) => void } = {},
) {
  const { message } = App.useApp();
  const client = useQueryClient();
  return useMutation<R, ApiError, V>({
    mutationFn: run,
    onSuccess: (result, input) => {
      if (options.success) message.success(options.success);
      options.onSuccess?.(result, input);
    },
    onError: (error) => {
      const fields = Object.entries(error.fields)
        .map(([name, problem]) => `${name}: ${problem}`)
        .join(", ");
      message.error(fields ? `${error.message} (${fields})` : error.message);
    },
    // Also after a failure: a 409 means what is on screen is out of date.
    onSettled: () => {
      for (const key of options.invalidate ?? []) client.invalidateQueries({ queryKey: [key] });
    },
  });
}

/**
 * The Idempotency-Key of one money operation. It stays the same while the same values are retried,
 * so a repeated click or a retry after a timeout cannot pay twice.
 */
export function useIdempotencyKey() {
  const last = useRef<{ body: string; key: string } | null>(null);
  return {
    keyFor(operation: unknown): string {
      const body = JSON.stringify(operation);
      if (last.current?.body !== body) last.current = { body, key: crypto.randomUUID() };
      return last.current.key;
    },
    done() {
      last.current = null;
    },
  };
}
