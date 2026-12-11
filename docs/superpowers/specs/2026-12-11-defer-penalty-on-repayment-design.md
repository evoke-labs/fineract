# Defer penalties on repayment — design

## Intent
When a loan officer posts a repayment they can choose how much of the outstanding
penalties to collect now. Penalty not collected is *deferred*: it stays outstanding
and is collected by a later repayment. The rest of the payment flows on to
interest / principal / fees in the product's normal order.

## Decisions (from the requester)
- Defer only (not waive, not reduce).
- Backend and frontend both.
- Visible/usable only with a permission.
- History is kept in its own table, no generic audit table.

## Approach
Per-transaction row in `m_loan_transaction_penalty_deferral` (same pattern as
`m_loan_transaction_waive_flag`): PK = loan_transaction_id, stores the amount the
officer chose to collect, the penalty outstanding before the repayment, the amount
deferred, who and when. That row is both the audit history and the input to replay:
Fineract re-processes every repayment on backdated changes/reversals, so the cap
must live on the transaction and be copied by `LoanTransaction.copyTransactionProperties`.

Processors call a shared `payPenalty(...)` helper that honours the per-transaction
penalty budget; with no deferral row behaviour is unchanged.

API: optional `penaltyAmountToCollect` on `POST /loans/{id}/transactions?command=repayment`.
Requires permission `DEFERPENALTY_LOAN`. Rejected if negative; ignored-as-no-cap if
>= outstanding penalties (no row written).

## Non-goals
Waiving/reducing penalties, bulk/collection-sheet repayments (unchanged), changing GL.

## Calls made by me
- Permission name `DEFERPENALTY_LOAN`, not maker-checker.
- Row written only when a cap actually defers something.
