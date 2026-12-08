import { BarChart, LineChart } from "echarts/charts";
import { GridComponent, LegendComponent, TooltipComponent } from "echarts/components";
import * as echarts from "echarts/core";
import { CanvasRenderer } from "echarts/renderers";
import { useEffect, useRef } from "react";

// Only the parts used, to keep the chart chunk small.
echarts.use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer]);

export interface Series {
  name: string;
  data: number[];
}

export function Chart(props: { type: "line" | "bar"; categories: string[]; series: Series[]; title: string }) {
  const box = useRef<HTMLDivElement>(null);
  const chart = useRef<echarts.ECharts | null>(null);

  useEffect(() => {
    const element = box.current!;
    chart.current = echarts.init(element);
    const observer = new ResizeObserver(() => chart.current?.resize());
    observer.observe(element);
    return () => {
      observer.disconnect();
      chart.current?.dispose();
      chart.current = null;
    };
  }, []);

  useEffect(() => {
    chart.current?.setOption(
      {
        color: ["#6c4fb8", "#2f9e74", "#d9667f", "#c8892a"],
        // richText: tooltip text is drawn, never inserted into the page as HTML.
        tooltip: { trigger: "axis", renderMode: "richText" },
        legend: { top: 0 },
        grid: { left: 8, right: 8, bottom: 4, top: 36, containLabel: true },
        xAxis: { type: "category", data: props.categories },
        yAxis: { type: "value", minInterval: 1 },
        series: props.series.map((s) => ({ ...s, type: props.type })),
      },
      true,
    );
  }, [props.type, props.categories, props.series]);

  return <div ref={box} className="chart" role="img" aria-label={props.title} />;
}
