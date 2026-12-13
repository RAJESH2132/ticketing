# RBAC and Ownership

## 1. What and Why

- **What:** authorization decides what a logged-in user may do. Two separate checks:
  - **RBAC** (role-based access control): may your **role** do this **kind** of action? Roles
    USER, ORGANIZER, ADMIN; checked on the method with `@PreAuthorize("hasRole('ADMIN')")`.
  - **Ownership:** is this **particular** resource yours? Checked in the application layer by
    loading with id **and** owner (`findByIdAndOwnerId(id, me)`); not found → **404**.
- **Why:** authentication (P1-T1, P1-T2) only proves who you are. Without authorization any
  logged-in user could lock accounts, edit other organizers' events or read strangers' bookings.
- **Status codes:** 401 = unknown caller (no or bad token); 403 = known caller, wrong role;
  404 = someone else's resource (a 403 would confirm it exists and enable **enumeration**).
- **Roles flow:** `user_roles` table → `roles` claim in the access token at login → Spring
  authorities `ROLE_*` → `@PreAuthorize`. A role change takes effect with the next access token
  (≤ 15 minutes).
- **Production failure it prevents: IDOR** (Insecure Direct Object Reference, OWASP API #1
  "Broken Object Level Authorization"). A user changes `/bookings/123` to `/bookings/124` and gets
  a stranger's booking: the role check passed, but nobody checked ownership. Also **mass
  assignment**: a request body with `"roles": ["ADMIN"]` must never promote the caller.
- **In this project:** IDOR is proven first on "my sessions" (ADR-008); events (P1-T4) and
  bookings (P1-T7) join the same role matrix and get their own IDOR tests.

## 2. Minimal How

(filled during build)

## 3. How It Breaks

(filled during build)

## 4. How To Handle

(filled during build)

## 5. How To Check

### 5a. Evidence

### 5b. Break-it drills

## 6. Trade-offs

(filled during build)

## 7. Interview Line

(filled at the end)
