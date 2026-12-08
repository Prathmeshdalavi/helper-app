import { useState } from "react";
import { RouterProvider } from "react-router-dom";
import { createRouter } from "./router";

export default function SignedIn() {
  // Created once someone is signed in, so it opens the address that is in the bar.
  const [router] = useState(createRouter);
  return <RouterProvider router={router} />;
}
