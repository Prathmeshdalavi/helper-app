// A stand-in for the network: tests answer the requests the app makes and can inspect them.
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from "axios";
import axios from "axios";
import { http } from "@/api/client";

export interface Call {
  method: string;
  url: string;
  body: unknown;
  params: Record<string, unknown>;
  headers: Record<string, string>;
}

type Reply = { status?: number; data?: unknown; error?: { code: string; message: string; details?: unknown }; headers?: Record<string, string>; raw?: unknown };
type Handler = (call: Call) => Reply | Promise<Reply>;

export function fakeServer(handler: Handler) {
  const calls: Call[] = [];
  const adapter: AxiosAdapter = async (config: InternalAxiosRequestConfig) => {
    const call: Call = {
      method: (config.method ?? "get").toUpperCase(),
      url: (config.url ?? "").replace(/^\/api\/v1/, ""),
      body: typeof config.data === "string" ? JSON.parse(config.data) : config.data,
      params: config.params ?? {},
      headers: config.headers.toJSON() as Record<string, string>,
    };
    calls.push(call);
    const reply = await handler(call);
    const status = reply.status ?? 200;
    const response = {
      status,
      statusText: String(status),
      config,
      headers: reply.headers ?? {},
      data: reply.raw ?? { success: status < 400, data: reply.data, error: reply.error },
    };
    if (status >= 400) throw new AxiosError("Request failed", String(status), config, null, response);
    return response;
  };
  const previous = [http.defaults.adapter, axios.defaults.adapter] as const;
  http.defaults.adapter = adapter;
  axios.defaults.adapter = adapter;
  return {
    calls,
    restore() {
      [http.defaults.adapter, axios.defaults.adapter] = previous;
    },
  };
}
