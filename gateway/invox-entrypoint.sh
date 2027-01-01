#!/usr/bin/env sh
# Invox hardened wrapper entrypoint for WSO2 API Manager 4.7.0.
# Lives at /home/wso2carbon/invox-entrypoint.sh and delegates via exec to the base image's
# /home/wso2carbon/docker-entrypoint.sh (never overwriting it) to prevent self-recursion.
set -eu

APIM_HOME="${WSO2_SERVER_HOME:-/home/wso2carbon/wso2am-4.7.0}"
DEPLOYMENT_TOML="${APIM_HOME}/repository/conf/deployment.toml"
SECURITY_DIR="${APIM_HOME}/repository/resources/security"

# Escape backslash and double-quote for TOML basic strings; reject embedded newlines
escape_toml() {
    case "$1" in
        *"
"*)
            echo "ERROR: Newlines are forbidden in TOML configuration values." >&2
            exit 1
            ;;
    esac
    printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'
}

# 1. Fail-closed CORS validation (NEVER allow wildcard '*')
RAW_ORIGINS="${CORS_ALLOWED_ORIGINS:-http://localhost:5173,https://localhost:9443}"
TOML_ORIGINS=""
OLD_IFS="${IFS}"
IFS=","
for raw_origin in ${RAW_ORIGINS}; do
    origin=$(printf '%s' "${raw_origin}" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
    if [ -z "${origin}" ]; then
        continue
    fi
    if [ "${origin}" = "*" ]; then
        echo "ERROR: Wildcard '*' is forbidden in CORS_ALLOWED_ORIGINS." >&2
        exit 1
    fi
    escaped_origin=$(escape_toml "${origin}")
    if [ -n "${TOML_ORIGINS}" ]; then
        TOML_ORIGINS="${TOML_ORIGINS}, \"${escaped_origin}\""
    else
        TOML_ORIGINS="\"${escaped_origin}\""
    fi
done
IFS="${OLD_IFS}"

if [ -z "${TOML_ORIGINS}" ]; then
    echo "ERROR: CORS_ALLOWED_ORIGINS resolved to an empty list." >&2
    exit 1
fi

# 2. Optional dedicated signing keystore (replaces default wso2carbon.jks in cloud/Azure)
# Supports either a mounted file (WSO2_KEYSTORE_PATH) or base64-encoded secret (WSO2_KEYSTORE_B64) for ACA.
if [ -n "${WSO2_KEYSTORE_B64:-}" ] && [ -z "${WSO2_KEYSTORE_PATH:-}" ]; then
    WSO2_KEYSTORE_PATH="/tmp/invox-apim.p12"
    if ! printf '%s' "${WSO2_KEYSTORE_B64}" | base64 -d > "${WSO2_KEYSTORE_PATH}" || [ ! -s "${WSO2_KEYSTORE_PATH}" ]; then
        echo "ERROR: Failed decoding WSO2_KEYSTORE_B64 into a non-empty keystore file." >&2
        exit 1
    fi
    chmod 600 "${WSO2_KEYSTORE_PATH}"
fi

CUSTOM_KEYSTORE_TOML=""
STRIP_KEYSTORE="0"
if [ -n "${WSO2_KEYSTORE_PATH:-}" ] && [ -f "${WSO2_KEYSTORE_PATH}" ]; then
    KEYSTORE_FILE=$(basename "${WSO2_KEYSTORE_PATH}")
    KEYSTORE_TYPE="${WSO2_KEYSTORE_TYPE:-PKCS12}"
    KEYSTORE_ALIAS="${WSO2_KEYSTORE_ALIAS:-invox-apim}"
    KEYSTORE_PASS="${WSO2_KEYSTORE_PASSWORD:?WSO2_KEYSTORE_PASSWORD is required when WSO2_KEYSTORE_PATH is set}"
    KEY_PASS="${WSO2_KEY_PASSWORD:-${KEYSTORE_PASS}}"

    cp "${WSO2_KEYSTORE_PATH}" "${SECURITY_DIR}/${KEYSTORE_FILE}"
    chmod 600 "${SECURITY_DIR}/${KEYSTORE_FILE}"

    ESC_KS_FILE=$(escape_toml "${KEYSTORE_FILE}")
    ESC_KS_TYPE=$(escape_toml "${KEYSTORE_TYPE}")
    ESC_KS_PASS=$(escape_toml "${KEYSTORE_PASS}")
    ESC_KS_ALIAS=$(escape_toml "${KEYSTORE_ALIAS}")
    ESC_KEY_PASS=$(escape_toml "${KEY_PASS}")
    STRIP_KEYSTORE="1"

    CUSTOM_KEYSTORE_TOML="
[keystore.primary]
file_name = \"${ESC_KS_FILE}\"
type = \"${ESC_KS_TYPE}\"
password = \"${ESC_KS_PASS}\"
alias = \"${ESC_KS_ALIAS}\"
key_password = \"${ESC_KEY_PASS}\"
"
fi

# 3. Optional custom Gateway vhost (required on Azure Container Apps so deploy-revision accepts ACA FQDN)
CUSTOM_VHOST_TOML=""
STRIP_GW_ENV="0"
if [ -n "${GATEWAY_VHOST:-}" ] && [ "${GATEWAY_VHOST}" != "localhost" ]; then
    ESC_VHOST=$(escape_toml "${GATEWAY_VHOST}")
    STRIP_GW_ENV="1"
    CUSTOM_VHOST_TOML="
[[apim.gateway.environment]]
name = \"Default\"
type = \"hybrid\"
gateway_type = \"Regular\"
provider = \"wso2\"
display_in_api_console = true
description = \"Invox Default Gateway\"
show_as_token_endpoint_url = true
service_url = \"https://localhost:\${mgt.transport.https.port}/services/\"
username = \"\${admin.username}\"
password = \"\${admin.password}\"
ws_endpoint = \"ws://localhost:9099\"
wss_endpoint = \"wss://localhost:8099\"
http_endpoint = \"http://${ESC_VHOST}\"
https_endpoint = \"https://${ESC_VHOST}\"
websub_event_receiver_http_endpoint = \"http://localhost:9021\"
websub_event_receiver_https_endpoint = \"https://localhost:8021\"
"
fi

# 3b. Optional super_admin password sync so WSO2_ADMIN_PASSWORD matches bootstrap-apim.sh
CUSTOM_ADMIN_TOML=""
STRIP_SUPER_ADMIN="0"
if [ -n "${WSO2_ADMIN_PASSWORD:-}" ]; then
    ESC_ADMIN_USER=$(escape_toml "${WSO2_ADMIN_USER:-admin}")
    ESC_ADMIN_PASS=$(escape_toml "${WSO2_ADMIN_PASSWORD}")
    STRIP_SUPER_ADMIN="1"
    CUSTOM_ADMIN_TOML="
[super_admin]
username = \"${ESC_ADMIN_USER}\"
password = \"${ESC_ADMIN_PASS}\"
create_admin_account = true
"
fi

# 4. Strip conflicting TOML sections cleanly before appending Invox hardened config
if [ -f "${DEPLOYMENT_TOML}" ]; then
    TMP_TOML="/tmp/invox-deployment.toml"
    awk -v strip_ks="${STRIP_KEYSTORE}" -v strip_gw="${STRIP_GW_ENV}" -v strip_sa="${STRIP_SUPER_ADMIN}" '
        /^# --- INVOX HARDENED CONFIG START ---/ { skip_block = 1; next }
        /^# --- INVOX HARDENED CONFIG END ---/   { skip_block = 0; next }
        skip_block { next }
        /^\[/ {
            if ($0 ~ /^\[apim\.cors\][[:space:]]*$/ ||
                $0 ~ /^\[apim\.jwt\][[:space:]]*$/ ||
                $0 ~ /^\[apim\.jwt\.gateway_generator\][[:space:]]*$/ ||
                (strip_ks == "1" && $0 ~ /^\[keystore\.primary\][[:space:]]*$/) ||
                (strip_gw == "1" && $0 ~ /^\[\[apim\.gateway\.environment\]\][[:space:]]*$/) ||
                (strip_sa == "1" && $0 ~ /^\[super_admin\][[:space:]]*$/)) {
                skip_section = 1
                next
            } else {
                skip_section = 0
            }
        }
        !skip_section { print }
    ' "${DEPLOYMENT_TOML}" > "${TMP_TOML}"

    cat >> "${TMP_TOML}" <<EOF

# --- INVOX HARDENED CONFIG START ---
[apim.jwt]
enable = true
encoding = "base64url"
header = "X-JWT-Assertion"
signing_algorithm = "SHA256withRSA"
enable_user_claims = true
enable_base64_padding = false
encode_x5t_without_padding = true

[apim.jwt.gateway_generator]
impl = "org.wso2.carbon.apimgt.common.gateway.jwtgenerator.APIMgtGatewayUrlSafeJWTGeneratorImpl"

[apim.cors]
enable = true
allow_origins = [${TOML_ORIGINS}]
allow_methods = ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"]
allow_headers = [
  "Authorization",
  "Access-Control-Allow-Origin",
  "Content-Type",
  "SOAPAction",
  "apikey",
  "Internal-Key",
  "X-Workspace-Token",
  "Idempotency-Key",
  "X-Correlation-Id",
  "If-None-Match"
]
expose_headers = ["ETag", "X-Correlation-Id", "Content-Disposition"]
allow_credentials = false
${CUSTOM_VHOST_TOML}
${CUSTOM_KEYSTORE_TOML}
${CUSTOM_ADMIN_TOML}
# --- INVOX HARDENED CONFIG END ---
EOF

    cp "${TMP_TOML}" "${DEPLOYMENT_TOML}"
    rm -f "${TMP_TOML}"
fi

# 5. Optional idempotent auto-bootstrap with bounded retry loop (survives transient webapp warmup races)
if [ "${INVOX_AUTO_BOOTSTRAP:-false}" = "true" ]; then
    (
        attempt=1
        max_retries=5
        while [ "${attempt}" -le "${max_retries}" ]; do
            echo "[invox-entrypoint] Auto-bootstrap attempt ${attempt}/${max_retries}..."
            if /home/wso2carbon/bootstrap-apim.sh; then
                echo "[invox-entrypoint] Auto-bootstrap succeeded on attempt ${attempt}."
                exit 0
            fi
            echo "[invox-entrypoint] Auto-bootstrap attempt ${attempt} failed; retrying in 15s..." >&2
            attempt=$((attempt + 1))
            sleep 15
        done
        echo "[invox-entrypoint] ERROR: Auto-bootstrap failed after ${max_retries} attempts." >&2
        exit 1
    ) >/tmp/invox-bootstrap.log 2>&1 &
fi

# Delegate cleanly to the stock WSO2 base image entrypoint
exec /home/wso2carbon/docker-entrypoint.sh "$@"
