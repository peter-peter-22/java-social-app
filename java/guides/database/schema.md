# Things to consider when designing database schema

---

## Access pattern asymmetry
If two different reads use only a subset of the columns, then separating the table is advised.

---