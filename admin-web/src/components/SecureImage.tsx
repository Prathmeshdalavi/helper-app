import { useQuery } from "@tanstack/react-query";
import { Button, Modal, Spin } from "antd";
import { useEffect, useState } from "react";
import { api } from "@/api/client";
import { ErrorState } from "./Page";

/**
 * A button that shows a protected picture. It is fetched with the access token only when opened, is
 * never put in a shareable address, and is dropped from memory when closed.
 */
export function SecureImage({ url, label }: { url: string; label: string }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button size="small" onClick={() => setOpen(true)}>
        {label}
      </Button>
      <Modal open={open} title={label} footer={null} onCancel={() => setOpen(false)} destroyOnHidden>
        <Picture url={url} alt={label} />
      </Modal>
    </>
  );
}

function Picture({ url, alt }: { url: string; alt: string }) {
  const query = useQuery({
    queryKey: ["file", url],
    queryFn: async () => (await api.blob(url)).data,
    gcTime: 0,
  });
  const [source, setSource] = useState<string>();
  useEffect(() => {
    if (!query.data) return;
    const next = URL.createObjectURL(query.data);
    setSource(next);
    return () => URL.revokeObjectURL(next);
  }, [query.data]);

  if (query.error) return <ErrorState error={query.error} />;
  if (!source) return <Spin />;
  return <img src={source} alt={alt} className="photo" />;
}
