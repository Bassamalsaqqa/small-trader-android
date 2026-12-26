# Android screens and permissions

The configured app opens sign-in and the merchant shell. [Local setup](LOCAL_ANDROID_HANDOFF.md) explains the alternate launch targets. The server authorizes the current workspace on every operation. A role label alone cannot authorize an action.

| Entry | Live behavior | Limits and recovery |
|---|---|---|
| Sign-in, MFA, workspace | Follow the server challenge and authorized company selection. | Reauthenticate after expiry or revocation. Keep unresolved records in their original scope. |
| Today and quick actions | Resume the basket or start a sale. Authorized totals come from Home. Open recent invoices, search or reports. | Sales include posted base-currency invoices before returns. Home sums positive base-currency amounts owed by active customers and due to active suppliers separately. Cash shows only the approved drawer used for shift counts. With cash access, `null` means unavailable and `"0.00"` means a known zero. Without access, hide the balance. |
| New sale and review | Find a saved item by name, code or verified barcode. Check quantity, unit, warehouse and price. | No live free-form item. [Search rules](workflows/product-picker.md) preserve leading zeros. Mobile discounts remain blocked. |
| Cash payment | Record full cash, change, credit or online partial payment for an eligible registered customer. | Check a lost reply using the same event. A pending local receipt carries a provisional reference. |
| Invoice history and receipt | Open the current invoice and review the document before Copy or Share. | A draft, void or unknown status cannot be treated as a paid sale. Share only reviewed content in the same unexpired session. |
| People, customers and statements | Select a customer, inspect amounts by currency and allocate a collection. | Separate invoice remainder, account balance and advance. Review the loaded statement before exporting. |
| Suppliers and purchases | Open supplier bills, record an itemized purchase, receive part of an order or pay against selected obligations. | Reload failed pages. Resolve a previous request before starting a replacement. Use Account for returns. |
| Products and stock | Management and a compatible backend allow creating an item with a public unit ID. Separate permissions govern costs and adjustments. Verify warehouse stock and movements. | New items start without stock. Retry a lost reply with the original details and key. After [verified rejection](../tools/paired/README.md#catalog-creation), review the correction and submit with a new key. Stock transfer preview cannot move goods. |
| Expenses | View authorized expenses and record one with expense-management access. | Check category, account and amount. Retain failed input for correction. |
| Financial reports and cash count | Review sales, cash activity, balances and treasury according to current permissions. Record a physical count explicitly. | A count leaves the shift open and posts no adjustment. See [cash-count limits](SHIFT_COUNT_CONTRACT_BLOCKER.md). |
| Profile and business settings | Check account, language, business identity and authorized settings. | Local display preferences do not change posting currency. Demo role switching stays isolated. |
| Staff workspace and recovery | Separate read workspace with a scoped outbox health check. | Never transfer pending work to another actor or company. |
| Restricted offline screen | Approved pilot only. A valid lease and verified catalogue permit provisional full-cash capture. | Separate waiting to send, no reply, rejection and confirmed delivery. Preserve the queue through restart. |

Manual barcode input, reviewed text, Copy and the Android share chooser are available where permitted. Camera scanning and Bluetooth printing are unavailable. A debug printer simulation cannot certify hardware. Test real upgrades, TalkBack, keyboard input and external devices under the [release procedure](RELEASING.md).
