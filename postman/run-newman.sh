#!/usr/bin/env bash
# Runs both Postman collections with Newman against a freshly started local simulation stack:
# the business-flow scenarios (all folders but the last), the operator redrive of the
# permanently failed notification, the last folder (recovery), and then the manual API collection.
# Usage (repository root, stack started with the simulation profile):
#   postman/run-newman.sh                     # everything
#   postman/run-newman.sh "01 <folder name>"  # one business-flow scenario
set -euo pipefail

cd "$(dirname "$0")/.."
if [ ! -f .env ]; then
  echo "Create .env from .env.example first (see README)." >&2
  exit 1
fi
set -a
. ./.env
set +a
: "${CUSTODY_WEBHOOK_SECRET:?Set CUSTODY_WEBHOOK_SECRET in .env}"
: "${DATABASE_MIGRATION_USERNAME:?Set DATABASE_MIGRATION_USERNAME in .env}"
: "${WEBHOOK_ALLOWED_HOSTS:?Set WEBHOOK_ALLOWED_HOSTS in .env}"

NEWMAN=(npx --yes newman@6.2.3)
FLOWS=postman/tumipay-business-flows-e2e.postman_collection.json
MANUAL=postman/tumipay-api-manual.postman_collection.json
umask 077
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
environment="$work/environment.json"

node -e '
  const fs = require("fs");
  const template = JSON.parse(fs.readFileSync("postman/local-synthetic.postman_environment.json", "utf8"));
  const env = process.env;
  const values = {
    base_url: `http://localhost:${env.HTTP_PORT || 8080}`,
    management_url: `http://localhost:${env.MANAGEMENT_HTTP_PORT || 8081}`,
    receiver_url: `http://localhost:${env.RECEIVER_PORT || 8090}`,
    webhook_host: env.WEBHOOK_ALLOWED_HOSTS.split(",")[0].trim(),
    custody_webhook_secret: env.CUSTODY_WEBHOOK_SECRET
  };
  template.values.forEach(v => { if (v.key in values) { v.value = values[v.key]; } });
  fs.writeFileSync(process.argv[1], JSON.stringify(template));
' "$environment"

if [ "$#" -gt 0 ]; then
  "${NEWMAN[@]}" run "$FLOWS" -e "$environment" --folder "$1" --timeout-request 15000
  exit 0
fi

folders=()
while IFS= read -r folder; do
  folders+=("$folder")
done < <(node -e '
  JSON.parse(require("fs").readFileSync(process.argv[1], "utf8")).item.forEach(f => console.log(f.name));
' "$FLOWS")
last_folder="${folders[${#folders[@]}-1]}"
main_folders=()
for folder in "${folders[@]}"; do
  if [ "$folder" != "$last_folder" ]; then
    main_folders+=(--folder "$folder")
  fi
done

"${NEWMAN[@]}" run "$FLOWS" -e "$environment" "${main_folders[@]}" \
  --timeout-request 15000 --export-environment "$environment"

failed_order="$(node -e '
  const values = JSON.parse(require("fs").readFileSync(process.argv[1], "utf8")).values || [];
  const entry = values.find(v => v.key === "redrive_pay_in_id");
  process.stdout.write(entry ? String(entry.value) : "");
' "$environment")"
if ! [[ "$failed_order" =~ ^[0-9a-f-]{36}$ ]]; then
  echo "The permanent-failure scenario did not record redrive_pay_in_id; cannot redrive." >&2
  exit 1
fi

docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U "$DATABASE_MIGRATION_USERNAME" -d tumipay -At -c \
  "SELECT redrive_notification(notification_id, 'newman-demonstration') FROM notification_delivery WHERE pay_in_id = '$failed_order' AND status = 'FAILED'"

"${NEWMAN[@]}" run "$FLOWS" -e "$environment" --folder "$last_folder" --timeout-request 15000

"${NEWMAN[@]}" run "$MANUAL" -e "$environment" --timeout-request 15000
