import { api } from "./client";

export type ExportFormat = "csv" | "xlsx" | "pdf";

export function fileNameFrom(disposition: unknown, fallback: string): string {
  const match = typeof disposition === "string" ? /filename="?([^";]+)"?/i.exec(disposition) : null;
  // Only the name: a path from a header must never decide where a file goes.
  return match?.[1]?.split(/[\\/]/).pop() || fallback;
}

/** Saves an export. `truncated` is true when the server cut the file at its row limit. */
export async function download(url: string, params: Record<string, unknown>, format: ExportFormat) {
  const reply = await api.blob(url, { ...params, format });
  const name = fileNameFrom(reply.headers["content-disposition"], `export.${format}`);
  const link = document.createElement("a");
  const href = URL.createObjectURL(reply.data);
  link.href = href;
  link.download = name;
  document.body.append(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(href);
  return { name, truncated: String(reply.headers["x-truncated"]) === "true" };
}
