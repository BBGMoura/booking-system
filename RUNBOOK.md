# Runbook

How the backend and UI are deployed, promoted, rolled back and checked. Every variable and secret
is listed in [CONFIG.md](CONFIG.md).

## How dev and production deploy

| | Dev | Production |
| --- | --- | --- |
| Backend | Merging to `master` runs `push_master_docker.yml`: build, push the image tagged with the commit SHA and `dev`, then call `RENDER_DEPLOY_HOOK_BACKEND_DEV` with that SHA | Run **Promote to production** |
| UI | Render deploys every push to `main` itself | Run **Promote to production** in booking-ui |
| Render workspace | Booking Portal Dev | Booking Portal Prod API, Booking Portal Prod UI |
| Blueprint | `render.yaml` (both repos) | `render.prod-api.yaml` (booking-system), `render.prod-ui.yaml` (booking-ui) |

Auto-deploy is off for every production service and for the dev backend. The database is on Neon
and is not part of any Blueprint.

## Promote to production

1. In GitHub, open **Actions → Promote to production** in the repo you are promoting and click
   **Run workflow**.
2. Leave **sha** empty to promote what is currently on dev, or paste a full 40-character commit SHA.
3. Approve the run when GitHub asks (the `production` environment needs a reviewer).
4. The backend workflow re-tags that image as `prod` and calls `RENDER_DEPLOY_HOOK_BACKEND_PROD`.
   The UI workflow calls `RENDER_DEPLOY_HOOK_UI_PROD` for that commit.
5. Run the checks below.

If the backend and UI changes depend on each other, promote the backend first.

## Roll back

Run **Promote to production** again with the SHA of the last good deploy. Find it in the earlier
runs of the workflow (the run summary shows the SHA) or in the commit history. Backend images are
kept on Docker Hub under every SHA tag, so any previous commit can be redeployed.

Flyway migrations are not undone by a rollback. If the bad release added a migration, check that the
older code still works with the newer schema, or restore the database (below).

## Where secrets live

| Secret | Lives in |
| --- | --- |
| `DOCKER_USERNAME`, `DOCKER_PASSWORD` | GitHub secrets, booking-system repo |
| `RENDER_DEPLOY_HOOK_BACKEND_DEV`, `RENDER_DEPLOY_HOOK_BACKEND_PROD` | GitHub secrets, booking-system repo. The prod hook comes from the prod API workspace |
| `RENDER_DEPLOY_HOOK_UI_PROD` | GitHub secrets, booking-ui repo. It comes from the prod UI workspace |
| `JWT_SECRET`, database and email credentials, bootstrap admin password | Render environment variables on each backend service (`sync: false` in the Blueprints) |
| Neon connection details | Neon console, copied into the Render variables |

GitHub secrets on the `production` environment are only readable by runs that were approved.
Never put a secret value in git.

## Restore the database from a Neon backup

1. In the Neon console open the production project, then **Backups** (or **Branches → Restore**).
2. Pick the point in time to restore to. Prefer **restoring to a new branch** first so you can look at
   the data before replacing anything.
3. Check the data on the new branch (for example connect with `psql` and look at the latest bookings).
4. To go live with it, either restore the production branch itself to that point, or change
   `POSTGRES_HOST`, `POSTGRES_DB`, `POSTGRES_USER` and `POSTGRES_PASSWORD` on the prod backend in Render to
   the restored branch and let it redeploy.
5. Run the checks below.

## Check after a deploy

Replace the hosts with the dev ones when checking dev.

- `https://api.acsdance.uk/actuator/health` returns `{"status":"UP"}`. Render's health check uses
  the same path.
- `https://booking.acsdance.uk` loads and shows the sign-in page.
- Sign in as an Admin and as a User.
- Open the bookings calendar and check bookings load.
- Create a booking, then cancel it.
- Request a password reset and check the email arrives, with a link to `https://booking.acsdance.uk/reset-password`.
- Check the browser console has no CORS errors.
- Check the Render logs for errors after start-up.

The free services in the prod workspaces are kept awake by the uptime check, not by a cron job.
