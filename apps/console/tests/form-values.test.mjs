import test from "node:test";
import assert from "node:assert/strict";
import { normalizeFormValues } from "../lib/form-values.ts";

test("normalizeFormValues converts number strings to numbers and omits blank values", () => {
  const fields = [
    { key: "amount", type: "number" },
    { key: "price", type: "currency" },
    { key: "title", type: "text" },
    { key: "remark", type: "textarea" },
    { key: "startDate", type: "date" },
  ];
  const out = normalizeFormValues(fields, {
    amount: "60000",
    price: "1200.50",
    title: "采购",
    remark: "",
    startDate: "   ",
    extraKeyNotInForm: "ignored",
  });
  assert.deepEqual(out, { amount: 60000, price: "1200.50", title: "采购" });
  assert.equal(typeof out.amount, "number");
});

test("normalizeFormValues keeps invalid non-empty number input as string so backend validation reports it", () => {
  const out = normalizeFormValues([{ key: "qty", type: "number" }], { qty: "abc" });
  assert.deepEqual(out, { qty: "abc" });
});
