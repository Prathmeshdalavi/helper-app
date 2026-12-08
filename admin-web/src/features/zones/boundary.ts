/** A quick shape check before sending; the server validates the geometry itself. */
export function boundaryProblem(text: string): string | null {
  if (!text.trim()) return null;
  try {
    const value = JSON.parse(text) as { type?: string; coordinates?: unknown };
    if (value.type !== "Polygon" && value.type !== "MultiPolygon") return "Use a GeoJSON Polygon or MultiPolygon";
    return Array.isArray(value.coordinates) ? null : "The coordinates are missing";
  } catch {
    return "This is not valid JSON";
  }
}
