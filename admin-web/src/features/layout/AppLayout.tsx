import { LogoutOutlined, MenuFoldOutlined, MenuOutlined, MenuUnfoldOutlined } from "@ant-design/icons";
import { Breadcrumb, Button, Drawer, Grid, Layout, Menu, Skeleton, Space, Tag } from "antd";
import { Suspense, useCallback, useState } from "react";
import { Link, Outlet, useLocation, useNavigate } from "react-router-dom";
import { useCan } from "@/features/auth/permissions";
import { signOut } from "@/features/auth/session";
import { useSession } from "@/features/auth/store";
import { useIdleTimeout } from "@/features/auth/useIdleTimeout";
import { label, shortId } from "@/lib/format";
import { Alerts } from "./Alerts";
import { ALL_ITEMS, NAV } from "./nav";

export function AppLayout() {
  const screens = Grid.useBreakpoint();
  const mobile = screens.lg === false;
  const [collapsed, setCollapsed] = useState(false);
  const [drawer, setDrawer] = useState(false);
  const can = useCan();
  const me = useSession((s) => s.me);
  const location = useLocation();
  const navigate = useNavigate();
  useIdleTimeout(useCallback(() => void signOut("idle"), []));

  const [section, detail] = location.pathname.split("/").filter(Boolean);
  const current = ALL_ITEMS.find((i) => i.path === `/${section ?? ""}`);

  const menu = (
    <Menu
      mode="inline"
      selectedKeys={[current?.path ?? ""]}
      onClick={({ key }) => {
        setDrawer(false);
        navigate(key);
      }}
      items={NAV.map((group) => ({
        type: "group" as const,
        key: group.label,
        label: collapsed && !mobile ? "" : group.label,
        children: group.items
          .filter((i) => can(i.permission))
          .map((i) => ({ key: i.path, icon: i.icon, label: i.label })),
      })).filter((group) => group.children.length > 0)}
    />
  );

  const brand = <div className="brand">{collapsed && !mobile ? "HC" : "HerCare Admin"}</div>;

  return (
    <Layout className="shell">
      <a className="skip-link" href="#content">
        Skip to content
      </a>
      {mobile ? (
        <Drawer
          open={drawer}
          onClose={() => setDrawer(false)}
          placement="left"
          size={260}
          title="HerCare Admin"
          styles={{ body: { padding: 0 } }}
        >
          <nav aria-label="Main">{menu}</nav>
        </Drawer>
      ) : (
        <Layout.Sider theme="light" width={244} collapsed={collapsed} className="sider">
          {brand}
          <nav aria-label="Main" className="sider-menu">
            {menu}
          </nav>
        </Layout.Sider>
      )}
      <Layout>
        <Layout.Header className="topbar">
          <Button
            type="text"
            aria-label={mobile ? "Open menu" : collapsed ? "Expand sidebar" : "Collapse sidebar"}
            icon={mobile ? <MenuOutlined /> : collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
            onClick={() => (mobile ? setDrawer(true) : setCollapsed((c) => !c))}
          />
          <Breadcrumb
            className="crumbs"
            items={[
              { title: <Link to="/">Home</Link> },
              ...(current && current.path !== "/"
                ? [{ title: detail ? <Link to={current.path}>{current.label}</Link> : current.label }]
                : []),
              ...(detail ? [{ title: shortId(detail) }] : []),
            ]}
          />
          <Space className="topbar-end">
            <Alerts />
            {!screens.xs && me && <Tag color="purple">{label(me.role)}</Tag>}
            <Button type="text" icon={<LogoutOutlined />} onClick={() => void signOut()} aria-label="Sign out">
              {screens.md ? "Sign out" : null}
            </Button>
          </Space>
        </Layout.Header>
        <Layout.Content className="content" id="content">
          <Suspense fallback={<Skeleton active paragraph={{ rows: 8 }} />}>
            <Outlet />
          </Suspense>
        </Layout.Content>
      </Layout>
    </Layout>
  );
}
