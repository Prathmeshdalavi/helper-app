import { Button, Form, Modal, type ButtonProps, type FormProps } from "antd";
import { useId, useState, type ReactNode } from "react";

/**
 * A button that opens a form. The dialog stays open while saving, so the same change cannot be sent
 * twice, and stays open with the values if the server refuses it.
 */
export function FormModal<V extends object>(props: {
  trigger: string;
  title: string;
  okText?: string;
  note?: ReactNode;
  initial?: Partial<V>;
  buttonProps?: ButtonProps;
  onSubmit: (values: V) => Promise<unknown>;
  formProps?: FormProps<V>;
  children: ReactNode;
}) {
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [form] = Form.useForm<V>();
  // Prefixes the field ids, so two forms with a field of the same name stay apart.
  const name = `form${useId().replace(/\W/g, "")}`;

  async function submit(values: V) {
    setBusy(true);
    try {
      await props.onSubmit(values);
      setOpen(false);
    } catch {
      // The message is shown by the action itself.
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <Button {...props.buttonProps} onClick={() => setOpen(true)}>
        {props.trigger}
      </Button>
      <Modal
        open={open}
        title={props.title}
        okText={props.okText ?? "Save"}
        confirmLoading={busy}
        onOk={() => form.submit()}
        onCancel={() => !busy && setOpen(false)}
        cancelButtonProps={{ disabled: busy }}
        destroyOnHidden
      >
        {props.note}
        <Form<V>
          {...props.formProps}
          name={name}
          form={form}
          layout="vertical"
          preserve={false}
          disabled={busy}
          initialValues={props.initial as V}
          onFinish={submit}
        >
          {props.children}
        </Form>
      </Modal>
    </>
  );
}
