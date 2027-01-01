#!/usr/bin/env sh
# Invox hardened wrapper entrypoint for WSO2 API Manager 4.7.0.
# Lives at /home/wso2carbon/invox-entrypoint.sh and delegates via exec to the base image's
# /home/wso2carbon/docker-entrypoint.sh (never overwriting it) to prevent self-recursion.
set -eu

APIM_HOME="${WSO2_SERVER_HOME:-/home/wso2carbon/wso2am-4.7.0}"
DEPLOYMENT_TOML="${APIM_HOME}/repository/conf/deployment.toml"
SECURITY_DIR="${APIM_HOME}/repository/resources/security"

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
    if [ -n "${TOML_ORIGINS}" ]; then
        TOML_ORIGINS="${TOML_ORIGINS}, \"${origin}\""
    else
        TOML_ORIGINS="\"${origin}\""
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
    printf '%s' "${WSO2_KEYSTORE_B64}" | base64 -d > "${WSO2_KEYSTORE_PATH}"
    chmod 600 "${WSO2_KEYSTORE_PATH}"
fi
CUSTOM_KEYSTORE_TOML=""
if [ -n "${WSO2_KEYSTORE_PATH:-}" ] && [ -f "${WSO2_KEYSTORE_PATH}" ]; then
    KEYSTORE_FILE=$(basename "${WSO2_KEYSTORE_PATH}")
    KEYSTORE_TYPE="${WSO2_KEYSTORE_TYPE:-PKCS12}"
    KEYSTORE_ALIAS="${WSO2_KEYSTORE_ALIAS:-invox-apim}"
    KEYSTORE_PASS="${WSO2_KEYSTORE_PASSWORD:?WSO2_KEYSTORE_PASSWORD is required when WSO2_KEYSTORE_PATH is set}"
    KEY_PASS="${WSO2_KEY_PASSWORD:-${KEYSTORE_PASS}}"

    cp "${WSO2_KEYSTORE_PATH}" "${SECURITY_DIR}/${KEYSTORE_FILE}"
    chmod 600 "${SECURITY_DIR}/${KEYSTORE_FILE}"

    CUSTOM_KEYSTORE_TOML="
[keystore.primary]
file_name = \"${KEYSTORE_FILE}\"
type = \"${KEYSTORE_TYPE}\"
password = \"${KEYSTORE_PASS}\"
alias = \"${KEYSTORE_ALIAS}\"
key_password = \"${KEY_PASS}\"
"
fi

# 3. Strip any existing conflicting TOML sections cleanly before appending Invox hardened config
if [ -f "${DEPLOYMENT_TOML}" ]; then
    STRIP_KEYSTORE="0"
    if [ -n "${CUSTOM_KEYSTORE_TOML}" ]; then
        STRIP_KEYSTORE="1"
    fi

    TMP_TOML="/tmp/invox-deployment.toml"
    awk -v strip_ks="${STRIP_KEYSTORE}" '
        /^# --- INVOX HARDENED CONFIG START ---/ { skip_block = 1; next }
        /^# --- INVOX HARDENED CONFIG END ---/   { skip_block = 0; next }
        skip_block { next }
        /^\[/ {
            if ($0 ~ /^\[apim\.cors\][[:space:]]*$/ ||
                $0 ~ /^\[apim\.jwt\][[:space:]]*$/ ||
                $0 ~ /^\[apim\.jwt\.gateway_generator\][[:space:]]*$/ ||
                (strip_ks == "1" && $0 ~ /^\[keystore\.primary\][[:space:]]*$/)) {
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
${CUSTOM_KEYSTORE_TOML}
# --- INVOX HARDENED CONFIG END ---
EOF

    mv "${TMP_TOML}" "${DEPLOYMENT_TOML}"
fi

# 4. Optional idempotent auto-bootstrap (re-publishes Key Manager, InvoxWebApp & 8 APIs after boot)
if [ "${INVOX_AUTO_BOOTSTRAP:-false}" = "true" ]; then
    /home/wso2carbon/bootstrap-apim.sh >/tmp/invox-bootstrap.log 2>&1 &
fi

# Delegate cleanly to the stock WSO2 base image entrypoint
exec /home/wso2carbon/docker-entrypoint.sh "$@"
