---
name: ide-update-cycle
description: Run the whole IDE update cycle unattended - check for new IDE versions, build every platform against them, analyze, decide by a fixed policy, apply and prove the fixes, and open one pull request. Typing the command is the go-ahead for the commits, the push of the cycle branch and the PR; the PR is never merged.
disable-model-invocation: true
---

# IDE update cycle: loop → report → fixes → PR

This chains `/ide-update-loop` and `/ide-update-fix` and replaces the user's "which items?" answer with the
policy below. It reuses their instructions and scripts and doesn't repeat them:

- `.claude/skills/ide-update-loop/SKILL.md`: Check, Build, Analyze, Report
- `.claude/skills/ide-update-fix/SKILL.md`: Apply, Verify
- scripts in `.claude/skills/ide-update-loop/scripts/`

`$ARGUMENTS` may name environments (`262 263`), `full-tests`, or `report-only` (stop after step 2 with no
branch changes).

**What the command authorizes:** a worktree and branch `ide-update/<YYYY-MM-DD>`, commits on it, pushing
that branch, and opening a pull request against `main`. Nothing else: no merge, no push to `main`, no
change to the main checkout, no other branch.

A full cycle takes 2–4 hours, mostly builds. Run them in the background and wait for the exit
notification instead of polling.

## 0. Workspace

1. `git fetch origin`. If an open PR from an `ide-update/` branch exists (`gh pr list --state open --search "head:ide-update/"`),
   stop: report it and ask whether to continue that branch instead.
2. Create the worktree from `origin/main`:
   `git worktree add .claude/worktrees/ide-update-<date> -b ide-update/<date> origin/main`.
   Other sessions use the main checkout, so never switch its branch.
3. From here on, pass `--repo-root <worktree>` to every script, and pass the shared IDE cache to every build:
   `--gradle-arg=-Porg.jetbrains.intellij.platform.intellijPlatformIdesCache=<main checkout>/.intellijPlatform/ides`.

Done when the worktree is at `origin/main` on the new branch and no other cycle PR is open.

## 1. Loop

Follow steps 1–3 of the loop skill in the worktree: Check, Build every environment with a bump (one
background command can build them one after another), and Analyze every group to a cause.

Stop with a short report, and no branch or PR, when there are no bumps.

## 2. Decide

Write the loop's `report.md` (its step 4), then add **Decisions** to it, item by item, by this policy:

| Situation | Decision |
|---|---|
| Environment green on the proposed versions | **accept** the bump |
| Red, and every group has a cause and a minimal fix (compile adaptation, module declaration, build script, test adjusted to an intended platform change) | **accept** the bump and the fixes, as candidates: each stays only if step 3 proves it |
| A group marked "needs investigation", an unexplained `new` signature, or a fix that changes what users see or would need a design choice | **hold back** that environment: it keeps its current versions; the report says why and what was tried |
| `flake` or `environment` group that is green after one rerun | not an item |
| Product marked **(not built)** (`pycharmVersion`) | follows its environment's decision; listed as unverified |
| New platform branch (e.g. 271) | note only: supporting it is `documentation/SupportNewPlatformVersion.md` |

With `report-only`, stop here: give the report path and the decisions.

Done when every item is accepted or held back, with a reason.

## 3. Fix

For the accepted items, follow steps 2–3 of the fix skill in the worktree: write the bumps, make each fix,
rebuild with `--no-overrides --label fix<k>`, compare, and compile the other environments (`--label cross`).

- A fix not proven after three iterations: revert it and hold back its environment, including the bump.
- A held-back environment's properties file must end up unchanged (`git diff gradle-<N>.properties` is empty).

Done when every environment that keeps a bump is green on compile, test and verify, every other
environment compiles, and the report's "Fix results" section is written.

## 4. Pull request

If nothing was accepted, there is no PR: end with the report.

Otherwise, in the worktree:

1. Commits: one for the version bumps (`Update IDE versions: 252 → 2025.2.6.5, …`), then one per fix with
   the cause in the body. Use the repository's usual commit style.
2. `git push -u origin ide-update/<date>`.
3. `gh pr create --base main --head ide-update/<date>`. Title: `Update IDE versions (<date>)`. Body:
   - versions table: environment, product, from → to, stages verified locally;
   - fixes: cause, change, environments it touches;
   - held back: environment, reason, evidence, what was tried;
   - not covered: products not built, runtime-only breakage, environments outside CI (CI builds only
     `ci_environments`);
   - the local run directory, as a reference for whoever reruns it.
4. Do not merge. CI rechecks its environments, and a human reviews.

Done when the PR is open and its link, the accepted and held-back environments, and anything not verified
are in the final message.
