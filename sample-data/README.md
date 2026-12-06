# Sample data (assignment brief §18)

Two organizations, 3 PDFs each (written for this project, not copied from anywhere), and 12 questions with
expected outcomes — covering direct, procedural, policy, comparison, multi-condition (5), a question needing
multiple decisions, and two not-in-knowledge-base cases.

| Org | PDFs |
|---|---|
| Riverside University | `riverside-university/Scholarship_Rules.pdf`, `Student_Leave_Policy.pdf`, `Exam_Procedures.pdf` |
| Northwind Corp | `northwind-corp/Employee_Leave_Policy.pdf`, `Remote_Work_Policy.pdf`, `Expense_Reimbursement.pdf` |

Riverside's and Northwind's leave policies deliberately state different numbers (12 days vs 20 days) for the
same question wording, so a tenant-isolation slip is easy to spot (see Q9 in `questions.json`).

## Run it

With the backend running (`docs/STATUS-AND-RUNBOOK.md` §2.5):

```powershell
cd sample-data
.\seed.ps1
```

It registers both organizations (or logs in if already registered), uploads each org's PDFs, waits for them to
reach `READY`, and prints each assistant's URL, token and admin login.

Then ask each question from `questions.json` against the assistant token for its `org`:

```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/ask -ContentType 'application/json' `
  -Body (@{ assistantToken = '<token>'; question = '...'; includeTrace = $true } | ConvertTo-Json)
```

## `questions.json`

Each entry has the question text, `expectedOutcome` (`ANSWERED` / `UNANSWERED`), and where relevant
`expectedVerdict`, `expectedDecisions` (key, type, adapter, value) and the document/page the answer should cite.
A few entries carry a `note`: a known, already-documented limitation (see
`docs/STATUS-AND-RUNBOOK.md` §1.3 and §1.5) that can change the observed outcome without it being a regression —
read the note before treating a mismatch there as a bug.
