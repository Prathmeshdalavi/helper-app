import { useEffect } from "react";

export const IDLE_LIMIT_MS = 15 * 60 * 1000;
const KEY = "hercare.admin.lastActivity";

/**
 * Signs out after 15 minutes without input. The time of the last input is shared between tabs, so
 * working in one tab keeps the others signed in. Polling does not count as activity.
 */
export function useIdleTimeout(onIdle: () => void, limit = IDLE_LIMIT_MS) {
  useEffect(() => {
    let written = 0;
    const touch = () => {
      const now = Date.now();
      if (now - written < 5000) return;
      written = now;
      localStorage.setItem(KEY, String(now));
    };
    const check = () => {
      if (Date.now() - Number(localStorage.getItem(KEY)) >= limit) onIdle();
    };
    touch();
    const events = ["pointerdown", "keydown", "wheel", "touchstart"] as const;
    events.forEach((name) => window.addEventListener(name, touch, { passive: true }));
    document.addEventListener("visibilitychange", check);
    const timer = window.setInterval(check, 10000);
    return () => {
      events.forEach((name) => window.removeEventListener(name, touch));
      document.removeEventListener("visibilitychange", check);
      window.clearInterval(timer);
    };
  }, [onIdle, limit]);
}
