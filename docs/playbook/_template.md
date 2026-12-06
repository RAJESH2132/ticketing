# <Topic Name>

<!-- Copy this file to docs/playbook/<card-name>.md, using the exact card name from the task in
     SPEC section 8. Keep every section; write short, concrete bullets. -->

## 1. What and Why

- What it is, in one or two plain sentences.
- Why it exists: the problem it solves in this project.
- One real production failure it prevents.

## 2. Minimal How

- The smallest correct setup: files, annotations, config, commands.
- A short code or config snippet from this project (not a generic tutorial).

## 3. How It Breaks

- The ways it fails in practice (misconfiguration, concurrency, load, missing dependency).
- For each: what you'd see (error, log line, metric, wrong data).

## 4. How To Handle

- The fix or guard for each failure in section 3, and which test or check proves it.

## 5. How To Check

- Commands and URLs to inspect it.

### 5a. Evidence (date)

- Real output from this project: red first, then green; logs, test summaries, metrics.

### 5b. Break-it drills

1. **Drill name** (date): what was changed, the prediction, the actual output (pasted), the
   cause, and how it was undone.

## 6. Trade-offs

- The options that were considered, and what each one costs.

## 7. Interview Line

**30 seconds:** one paragraph a non-specialist interviewer can follow.

**3 minutes:** the 30-second answer plus 4-5 numbered points: mechanism, a failure you saw,
the trade-off, and what you'd do at larger scale.
