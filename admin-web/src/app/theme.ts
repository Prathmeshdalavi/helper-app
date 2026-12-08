import type { ThemeConfig } from "antd";

export const theme: ThemeConfig = {
  token: {
    // The brand purple, darkened enough for white button text to stay readable.
    colorPrimary: "#6c4fb8",
    colorInfo: "#6c4fb8",
    colorTextBase: "#30283d",
    colorBorderSecondary: "#eae5ef",
    colorBgLayout: "#faf8ff",
    borderRadius: 8,
    fontFamily: 'Inter, "Segoe UI", system-ui, -apple-system, sans-serif',
  },
  components: {
    Layout: { headerBg: "#ffffff", headerPadding: "0 16px", headerHeight: 56 },
    Menu: { itemSelectedBg: "#f3edfc" },
    Table: { headerBg: "#f7f4fd" },
  },
};
