# Microsoft Store Automated Release Setup (`Piyushambhore/universal-remote`)

Workflow: [msstore-release.yml](file:///D:/LuckyRemoteUniversal/.github/workflows/msstore-release.yml)  
Product ID: `9P23PZTNDNS8`  
Reserved Identity: `Piyush22.UniversalRemotePCCompanion` · `CN=14A4B7CA-73E1-4D3B-845A-F525A2AD271D` · `Piyush22`

> **Wait for first approval first:** Do **not** enable `MSSTORE_PUBLISH_ENABLED` until MSIX `0.7.1.0` completes its current certification and is live in the Microsoft Store. The script also fails closed if `msstore submission status` reports any ongoing certification or no prior published submission.

## Can an individual developer account enable the Store Submission API / `msstore` CLI?

Per Microsoft Learn documentation, **personal Microsoft Accounts (MSA) cannot authenticate directly with the `msstore` CLI or Store submission API.** You must have a **Microsoft Entra ID (Azure AD) tenant** associated with your Partner Center account (Partner Center allows associating an existing tenant or creating one under **Account settings → Tenants**), register an Entra ID application in that tenant, and assign that app the **Manager** role in Partner Center. If your individual account cannot associate/create an Entra ID tenant in your region/tier, keep manual Partner Center MSIX uploads using `store/Package-Msix.ps1`.

## Required GitHub Actions Environment

1. Create a GitHub Environment named **`microsoft-store-production`** in **Settings → Environments**.
2. Enable **Required reviewers** (add Piyush) so every live Store submission requires explicit human approval.
3. Restrict deployment branches/tags to protected release tags (`v*`) if desired.

## Exact Secret Names (inside `microsoft-store-production` only)

| Secret name | Where to get it |
|---|---|
| `PARTNER_CENTER_TENANT_ID` | Microsoft Entra admin center → Identity → Overview → Tenant ID |
| `PARTNER_CENTER_SELLER_ID` | Partner Center → Account settings → Legal info / Developer settings → Seller ID |
| `PARTNER_CENTER_CLIENT_ID` | Entra ID app registration → Application (client) ID |
| `PARTNER_CENTER_CLIENT_SECRET` | Entra ID app registration → Certificates & secrets (rotate before expiry) |

## Exact Partner Center Permissions

- Under **Partner Center → Account settings → User management → Microsoft Entra applications**, add the registered Entra ID app and assign the **Manager** role. (No Global Admin / Owner permissions needed.)

## Opt-In Variables (disabled by default)

| Variable | Default | Purpose |
|---|---|---|
| `MSSTORE_PUBLISH_ENABLED` | unset / `false` | Must be `'true'` to allow the isolated `publish-msstore` job to run. |
| `MSSTORE_LAST_PUBLISHED_VERSION` | `0.7.1` | Floor version; tags `<=` this version never publish. Update after each live Store release. |
| `MSSTORE_COMMIT_SUBMISSION` | `false` | Keeps submissions as **drafts (`--noCommit`)** until explicitly set to `'true'`. |

## What Still Requires Piyush's Approval

- Confirming initial `0.7.1.0` certification has finished and is live.
- Associating/verifying an Entra ID tenant and Manager app registration (or staying manual).
- Creating the `microsoft-store-production` Environment and adding the 4 secrets.
- Setting `MSSTORE_PUBLISH_ENABLED=true` (and optionally `MSSTORE_COMMIT_SUBMISSION=true` after testing a draft upload).
- Approving each future semantic release tag `vX.Y.Z` (`> 0.7.1`) created from `main`.
