import { App, Button, type ButtonProps } from "antd";
import type { ReactNode } from "react";

/** A button whose action happens only after a confirmation dialog. */
export function ConfirmButton(
  props: ButtonProps & { title: string; description?: ReactNode; onConfirm: () => Promise<unknown> },
) {
  const { modal } = App.useApp();
  const { title, description, onConfirm, children, ...button } = props;
  return (
    <Button
      {...button}
      onClick={() =>
        modal.confirm({
          title,
          content: description,
          okText: "Confirm",
          okButtonProps: { danger: button.danger },
          // The dialog shows a spinner until this settles; the action reports its own errors.
          onOk: () => onConfirm().catch(() => undefined),
        })
      }
    >
      {children}
    </Button>
  );
}
