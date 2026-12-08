import axios, { AxiosError, type AxiosRequestConfig } from "axios";
import { env } from "@/config/env";
import { useSession } from "@/features/auth/store";

export interface ApiResponse<T> {
  success: boolean;
  data?: T;
  error?: { code: string; message: string; details?: unknown };
  timestamp: string;
}

/** One failed API call, with the backend's own code and message when it sent them. */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: string,
    readonly fields: Record<string, string> = {},
  ) {
    super(message);
    this.name = "ApiError";
  }
}

export const http = axios.create({
  baseURL: env.apiBaseUrl,
  timeout: 20000,
  headers: { "Content-Type": "application/json" },
});

http.interceptors.request.use((config) => {
  const token = useSession.getState().token;
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

let refreshing: Promise<boolean> | null = null;

/** Renews the access token from the HttpOnly cookie. Parallel callers share one request. */
export function refreshSession(): Promise<boolean> {
  refreshing ??= axios
    .post<ApiResponse<{ accessToken: string }>>(`${env.apiBaseUrl}/auth/admin/refresh`, undefined, {
      timeout: 20000,
    })
    .then((reply) => {
      const token = reply.data.data?.accessToken;
      if (!token) return false;
      useSession.getState().setToken(token);
      return true;
    })
    .catch(() => false)
    .finally(() => {
      refreshing = null;
    });
  return refreshing;
}

type Retryable = AxiosRequestConfig & { retried?: boolean };

http.interceptors.response.use(undefined, async (error: AxiosError) => {
  const config = error.config as Retryable | undefined;
  const url = config?.url ?? "";
  if (error.response?.status === 401 && config && !config.retried && !url.startsWith("/auth/")) {
    config.retried = true;
    // A request refused with 401 was not carried out, so sending it again cannot repeat an action.
    if (await refreshSession()) return http(config);
    useSession.getState().end("expired");
  }
  throw await toApiError(error);
});

export async function toApiError(error: unknown): Promise<ApiError> {
  if (error instanceof ApiError) return error;
  if (!axios.isAxiosError(error) || !error.response) {
    return new ApiError("Cannot reach the server. Check your connection and try again.", 0, "NETWORK");
  }
  const { status, headers } = error.response;
  let body: unknown = error.response.data;
  // File downloads ask for a blob, so their error replies arrive as one too.
  if (typeof Blob !== "undefined" && body instanceof Blob) {
    try {
      body = JSON.parse(await body.text());
    } catch {
      body = undefined;
    }
  }
  const sent = (body as ApiResponse<unknown> | undefined)?.error;
  const fields: Record<string, string> = {};
  if (sent?.details && typeof sent.details === "object") {
    for (const [name, message] of Object.entries(sent.details as Record<string, unknown>)) {
      fields[name] = String(message);
    }
  }
  const wait = headers?.["retry-after"];
  const fallback =
    status === 403
      ? "Your role does not allow this."
      : status === 409
        ? "This was changed by someone else. Reload and try again."
        : status === 429
          ? `Too many requests. Try again ${wait ? `in ${wait} seconds` : "in a minute"}.`
          : status >= 500
            ? "The server could not complete this. Try again."
            : `Request failed (${status}).`;
  return new ApiError(sent?.message || fallback, status, sent?.code ?? String(status), fields);
}

async function unwrap<T>(request: Promise<{ data: ApiResponse<T> }>): Promise<T> {
  return (await request).data.data as T;
}

/** Drops empty filters so they are not sent as `?status=`. */
export function clean(params: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== ""));
}

export const api = {
  get: <T>(url: string, params?: Record<string, unknown>) =>
    unwrap<T>(http.get(url, { params: params && clean(params) })),
  post: <T>(url: string, body?: unknown, headers?: Record<string, string>) =>
    unwrap<T>(http.post(url, body, { headers })),
  put: <T>(url: string, body?: unknown) => unwrap<T>(http.put(url, body)),
  delete: <T>(url: string) => unwrap<T>(http.delete(url)),
  blob: async (url: string, params?: Record<string, unknown>) =>
    http.get<Blob>(url, { params: params && clean(params), responseType: "blob", timeout: 60000 }),
};
