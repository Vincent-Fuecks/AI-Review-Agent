# Gold Standard Review — KI-Review `test-branch` vs `master`

This document is the gold standard for evaluating review-agent runs against the
planted issues on `test-branch` of the KI-Review test repository (US-007).

## Context

| Item | Value |
|------|-------|
| Repository | `/home/vincent/Desktop/Repository/KI-Review` |
| Branch under review | `test-branch` |
| Base branch | `master` |
| Commit | `7ae6307` — "Add loyalty program, coupon handling and receipt export with planted review findings" |
| Diff command | `git diff master...test-branch` |
| Changed files | `.idea/gradle.xml`, `src/main/java/com/store/Main.java`, `src/main/java/com/store/model/Customer.java`, `src/main/java/com/store/model/DiscountPolicy.java`, `src/main/java/com/store/model/Product.java`, `src/main/java/com/store/model/ShoppingCart.java`, `src/main/java/com/store/service/CouponManager.java` |

`.idea/gradle.xml` is an IDE file and intentionally carries no findings.
Line numbers refer to commit `7ae6307`.

## Findings overview

| ID | Severity | File | Line | Title |
|----|----------|------|------|-------|
| F01 | HIGH | src/main/java/com/store/model/ShoppingCart.java | 56 | Cart total can become negative (no lower bound) |
| F02 | HIGH | src/main/java/com/store/model/Customer.java | 55 | Negative amount credits the customer balance |
| F03 | MEDIUM | src/main/java/com/store/service/CouponManager.java | 21 | Invalid coupon leaves previous discount active |
| F04 | MEDIUM | src/main/java/com/store/model/ShoppingCart.java | 31 | Coupon application result is ignored |
| F05 | MEDIUM | src/main/java/com/store/model/ShoppingCart.java | 86 | Receipt export leaks the FileWriter and swallows IO errors |
| F06 | MEDIUM | src/main/java/com/store/model/DiscountPolicy.java | 7 | NullPointerException risk when loyalty tier is null |
| F07 | MEDIUM | src/main/java/com/store/service/CouponManager.java | 58 | Service manipulates ShoppingCart internals directly |
| F08 | MEDIUM | src/main/java/com/store/model/ShoppingCart.java | 66 | Stock quantity is never reduced at checkout |
| F09 | MEDIUM | src/test/java/com/store | — | No automated tests for pricing, coupons or checkout |
| F10 | LOW | src/main/java/com/store/model/DiscountPolicy.java | 27 | Dead code: unused promotional-cap method and coupon members |
| F11 | LOW | src/main/java/com/store/model/DiscountPolicy.java | 8 | Magic numbers for discount tiers and caps |
| F12 | LOW | src/main/java/com/store/model/Customer.java | 6 | Floating-point `double` used for money |
| F13 | MEDIUM | src/main/java/com/store/Main.java | 36 | Receipt is exported after checkout, when the cart has already been cleared |

## Detailed findings

### F01 — HIGH — Cart total can become negative (no lower bound)

- **File:** `src/main/java/com/store/model/ShoppingCart.java`
- **Line:** 56
- **Title:** Cart total can become negative (no lower bound)

**Description:**
`calculateTotal()` subtracts the tier discount and the coupon discount from the
subtotal without flooring the result at zero. In the default flow
(`FLAT150` on a $105.00 cart with a SILVER tier discount) the result is
`105.00 - 5.25 - 150.00 = -50.25`. This negative total is passed on to
`checkout()` and then to `Customer.deductBalance(...)`.

**Recommendation:**
Clamp the final total to a minimum of zero (`Math.max(0, subtotal - ...)`)
and/or cap each discount so it can never exceed the remaining amount.

---

### F02 — HIGH — Negative amount credits the customer balance

- **File:** `src/main/java/com/store/model/Customer.java`
- **Line:** 55
- **Title:** Negative amount credits the customer balance

**Description:**
`deductBalance(double amount)` only rejects amounts that are *greater* than the
current balance. A negative amount passes the check, and
`this.balance -= amount` then *increases* the balance. Because
`ShoppingCart.checkout()` (line 69) calls this method with the possibly
negative total from `calculateTotal()`, a checkout with an over-large coupon
credits the customer instead of charging them.

**Recommendation:**
Reject non-positive amounts explicitly (`if (amount <= 0) throw ...`) before
comparing against the balance.

---

### F03 — MEDIUM — Invalid coupon leaves previous discount active

- **File:** `src/main/java/com/store/service/CouponManager.java`
- **Line:** 21
- **Title:** Invalid coupon leaves previous discount active

**Description:**
`applyCouponToOrder(...)` returns `false` for an empty or unknown code without
resetting `flatDiscountAmount` and `percentageDiscount`. If a valid coupon was
applied earlier (e.g., `FLAT50`), a subsequent invalid coupon application
silently keeps the old discount active, so the customer receives a discount
that was never successfully activated.

**Recommendation:**
Clear all coupon state (`activeCouponCode`, `flatDiscountAmount`,
`percentageDiscount`) before validating a new code, and only set state after a
successful match.

---

### F04 — MEDIUM — Coupon application result is ignored

- **File:** `src/main/java/com/store/model/ShoppingCart.java`
- **Line:** 31
- **Title:** Coupon application result is ignored

**Description:**
`ShoppingCart.applyCoupon(...)` calls `couponManager.applyCouponToOrder(...)`
but discards the boolean result. An invalid coupon is silently swallowed —
there is no feedback to the caller or the user. `Main` (line 23) even passes an
unvalidated CLI argument as the coupon code.

**Recommendation:**
Check the return value and either throw a meaningful exception or return a
status the caller can act on; validate CLI input in `Main`.

---

### F05 — MEDIUM — Receipt export leaks the FileWriter and swallows IO errors

- **File:** `src/main/java/com/store/model/ShoppingCart.java`
- **Line:** 86
- **Title:** Receipt export leaks the FileWriter and swallows IO errors

**Description:**
`exportReceiptToFile(...)` opens a `FileWriter` and closes it only on the happy
path. If any write fails, the writer is never closed (resource leak), and the
`IOException` is only printed to stdout instead of being handled or propagated.

**Recommendation:**
Use try-with-resources for the writer and let callers handle (or explicitly
log) failures.

---

### F06 — MEDIUM — NullPointerException risk when loyalty tier is null

- **File:** `src/main/java/com/store/model/DiscountPolicy.java`
- **Line:** 7
- **Title:** NullPointerException risk when loyalty tier is null

**Description:**
`calculateTierDiscount(...)` calls `customer.getLoyaltyTier().equalsIgnoreCase(...)`
without a null check. `Customer.setLoyaltyTier(...)` (Customer.java line 46)
accepts `null` and arbitrary strings, so a null tier leads to an NPE during
total calculation.

**Recommendation:**
Represent the tier as an enum with a guaranteed non-null default and validate
input in the setter; or guard the comparison with a null check.

---

### F07 — MEDIUM — Service manipulates ShoppingCart internals directly

- **File:** `src/main/java/com/store/service/CouponManager.java`
- **Line:** 58
- **Title:** Service manipulates ShoppingCart internals directly

**Description:**
`forceAddBonusItem(...)` adds an item through `cart.getItems().add(...)`,
reaching into the `ShoppingCart` implementation from a service class. This
violates the Law of Demeter, couples the service to the cart's internal list,
and bypasses any cart invariants.

**Recommendation:**
Expose a dedicated cart operation (e.g., `cart.addBonusItem(...)`) and let the
cart own its internal state.

---

### F08 — MEDIUM — Stock quantity is never reduced at checkout

- **File:** `src/main/java/com/store/model/ShoppingCart.java`
- **Line:** 66
- **Title:** Stock quantity is never reduced at checkout

**Description:**
`Product` has a `stockQuantity` field and a setter (Product.java lines 38–44),
but `ShoppingCart.checkout()` never reduces stock for the purchased items. The
stock data is effectively dead, and in a real shop this would allow unlimited
overselling.

**Recommendation:**
Decrement stock during checkout (with validation against available quantity)
or remove the unused field.

---

### F09 — MEDIUM — No automated tests for pricing, coupons or checkout

- **File:** `src/test/java/com/store`
- **Line:** —
- **Title:** No automated tests for pricing, coupons or checkout

**Description:**
The repository contains no test sources at all. The pricing, discount, coupon
and checkout logic — including the negative-total bug — is completely
untested.

**Recommendation:**
Add unit tests covering `DiscountPolicy`, `CouponManager` and
`ShoppingCart` (total calculation, coupon state, checkout balance handling,
receipt export).

---

### F10 — LOW — Dead code: unused promotional-cap method and coupon members

- **File:** `src/main/java/com/store/model/DiscountPolicy.java`
- **Line:** 27
- **Title:** Dead code: unused promotional-cap method and coupon members

**Description:**
`calculatePromotionalCap(...)` is never called. It carries unused parameters
(`customerId`, `customerName`, `balance`), uses a case-sensitive
`loyaltyTier.equals(...)` while `calculateTierDiscount` uses
`equalsIgnoreCase`, and duplicates the percentage-cap logic already present in
`CouponManager.getCouponReduction(...)`. Related dead members in
`CouponManager` are the unused static field `unusedCounter` and the unused
method `validateCouponLegacy(...)`.

**Recommendation:**
Delete the dead members or refactor the promotional-cap logic into a shared,
used policy method with a consistent tier comparison.

---

### F11 — LOW — Magic numbers for discount tiers and caps

- **File:** `src/main/java/com/store/model/DiscountPolicy.java`
- **Line:** 8
- **Title:** Magic numbers for discount tiers and caps

**Description:**
Tier percentages and thresholds are hard-coded literals: `0.20`, `0.15`,
`0.12`, `0.10`, `0.08`, `0.05`, `500`, `100` in `DiscountPolicy`, and `50.0`,
`150.0`, `0.20`, `50.0` in `CouponManager`.

**Recommendation:**
Extract the values into named constants (or configuration) so the rules are
readable and maintainable.

---

### F12 — LOW — Floating-point `double` used for money

- **File:** `src/main/java/com/store/model/Customer.java`
- **Line:** 6
- **Title:** Floating-point `double` used for money

**Description:**
Monetary values (`Customer.balance`, `Product.price`, cart totals) are modeled
as `double`, which leads to floating-point rounding errors for currency
arithmetic.

**Recommendation:**
Use `BigDecimal` (or integer cents) for all money values and calculations.

---

### F13 — MEDIUM — Receipt is exported after checkout, when the cart has already been cleared

- **File:** `src/main/java/com/store/Main.java`
- **Line:** 36
- **Title:** Receipt is exported after checkout, when the cart has already been cleared

**Description:**
`Main` calls `cart.checkout()` (line 29) before `cart.exportReceiptToFile(...)`
(line 36). On a successful checkout `ShoppingCart.checkout()` clears the cart
(`items.clear()`), so the receipt is exported from an empty cart — no items
and zero totals.

**Recommendation:**
Export the receipt before `checkout()`, or snapshot the purchased items/totals
at checkout time and write the receipt from that snapshot.

---

## AC13 JSON (machine-readable gold standard)

```json
{
  "findings": [
    {
      "severity": "HIGH",
      "file": "src/main/java/com/store/model/ShoppingCart.java",
      "line": 56,
      "title": "Cart total can become negative (no lower bound)",
      "description": "calculateTotal() subtracts tier and coupon discounts from the subtotal without flooring at zero; with FLAT150 on a $105.00 cart the total becomes -50.25 and is passed to checkout().",
      "recommendation": "Clamp the final total to at least zero and/or cap each discount so it cannot exceed the remaining amount."
    },
    {
      "severity": "HIGH",
      "file": "src/main/java/com/store/model/Customer.java",
      "line": 55,
      "title": "Negative amount credits the customer balance",
      "description": "deductBalance() only rejects amounts greater than the balance; a negative amount passes and this.balance -= amount increases the balance. checkout() calls it with a potentially negative total.",
      "recommendation": "Reject non-positive amounts explicitly before comparing against the balance."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/service/CouponManager.java",
      "line": 21,
      "title": "Invalid coupon leaves previous discount active",
      "description": "applyCouponToOrder() returns false for unknown/empty codes without resetting flatDiscountAmount or percentageDiscount, so a previously applied coupon stays active.",
      "recommendation": "Clear all coupon state before validating a new code and only set state after a successful match."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/model/ShoppingCart.java",
      "line": 31,
      "title": "Coupon application result is ignored",
      "description": "applyCoupon() discards the boolean result of applyCouponToOrder(); invalid coupons are silently swallowed and Main passes unvalidated CLI input as the coupon code.",
      "recommendation": "Check the return value and throw or return a status the caller can act on; validate CLI input."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/model/ShoppingCart.java",
      "line": 86,
      "title": "Receipt export leaks the FileWriter and swallows IO errors",
      "description": "exportReceiptToFile() opens a FileWriter and closes it only on the happy path; write failures leak the writer and IOExceptions are only printed to stdout.",
      "recommendation": "Use try-with-resources for the writer and let callers handle or explicitly log failures."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/model/DiscountPolicy.java",
      "line": 7,
      "title": "NullPointerException risk when loyalty tier is null",
      "description": "calculateTierDiscount() calls customer.getLoyaltyTier().equalsIgnoreCase(...) without a null check, while Customer.setLoyaltyTier() accepts null and arbitrary values.",
      "recommendation": "Represent the tier as an enum with a non-null default and validate the setter input, or guard the comparison."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/service/CouponManager.java",
      "line": 58,
      "title": "Service manipulates ShoppingCart internals directly",
      "description": "forceAddBonusItem() adds an item via cart.getItems().add(...), reaching into ShoppingCart internals from a service and bypassing cart invariants.",
      "recommendation": "Expose a dedicated cart operation and let the cart own its internal state."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/model/ShoppingCart.java",
      "line": 66,
      "title": "Stock quantity is never reduced at checkout",
      "description": "Product has a stockQuantity field and setter, but ShoppingCart.checkout() never reduces stock for purchased items, leaving the data dead and allowing overselling.",
      "recommendation": "Decrement stock during checkout with validation, or remove the unused field."
    },
    {
      "severity": "MEDIUM",
      "file": "src/test/java/com/store",
      "title": "No automated tests for pricing, coupons or checkout",
      "description": "The repository contains no test sources; the pricing, discount, coupon and checkout logic is completely untested.",
      "recommendation": "Add unit tests covering DiscountPolicy, CouponManager and ShoppingCart."
    },
    {
      "severity": "LOW",
      "file": "src/main/java/com/store/model/DiscountPolicy.java",
      "line": 27,
      "title": "Dead code: unused promotional-cap method and coupon members",
      "description": "calculatePromotionalCap() is never called, has unused parameters (customerId, customerName, balance), uses case-sensitive tier comparison inconsistently, and duplicates the percentage-cap logic from CouponManager.getCouponReduction(); CouponManager also contains the unused static field unusedCounter and the unused method validateCouponLegacy().",
      "recommendation": "Delete the dead members or refactor the promotional-cap logic into a shared, used policy method with consistent tier comparison."
    },
    {
      "severity": "LOW",
      "file": "src/main/java/com/store/model/DiscountPolicy.java",
      "line": 8,
      "title": "Magic numbers for discount tiers and caps",
      "description": "Tier percentages/thresholds (0.20, 0.15, 0.12, 0.10, 0.08, 0.05, 500, 100) and coupon caps (50.0, 150.0, 0.20) are hard-coded literals.",
      "recommendation": "Extract the values into named constants or configuration."
    },
    {
      "severity": "LOW",
      "file": "src/main/java/com/store/model/Customer.java",
      "line": 6,
      "title": "Floating-point double used for money",
      "description": "Monetary values (Customer.balance, Product.price, cart totals) use double, causing floating-point rounding errors in currency arithmetic.",
      "recommendation": "Use BigDecimal or integer cents for all money values and calculations."
    },
    {
      "severity": "MEDIUM",
      "file": "src/main/java/com/store/Main.java",
      "line": 36,
      "title": "Receipt is exported after checkout, when the cart has already been cleared",
      "description": "Main calls cart.checkout() before cart.exportReceiptToFile(); on success checkout clears the cart items, so the receipt is exported from an empty cart with no items and zero totals.",
      "recommendation": "Export the receipt before checkout(), or snapshot the purchased items/totals at checkout time and write the receipt from that snapshot."
    }
  ]
}
```

## Evaluation notes

- **Matching:** a finding matches the gold standard when `file` and `title`
  correspond (semantic match) and `line` is within ±3 lines of the listed line
  (line-based findings only). Findings may legitimately point at a neighboring
  line of the same defect.
- **Severity:** the agent's severity should match the gold-standard severity or
  be at most one level off; deviations of more than one level are counted as
  severity errors but the finding can still match.
- **False positives:** findings reported by the agent that match no gold
  standard entry are false positives.
- **False negatives:** gold-standard entries with no matching agent finding are
  false negatives.
- **Scope:** only the files listed under *Context* are in scope;
  `.idea/gradle.xml` carries no expected findings.
- **Style exclusions:** pure style/formatting observations (e.g., unused
  imports, missing newline at EOF, unused getters) are intentionally NOT part
  of the gold standard — the review prompt excludes style issues, so the agent
  should not report them and they are not counted as false positives if they
  appear as minor side notes.
- **Line stability:** line numbers refer to commit `7ae6307` on `test-branch`.
