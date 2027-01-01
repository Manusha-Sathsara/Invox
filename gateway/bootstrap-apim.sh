#!/usr/bin/env sh
# Idempotent fail-loud POSIX bootstrapper for WSO2 APIM 4.7.0 (Docker Compose & Azure Container Apps).
# Waits for DCR/Publisher readiness on port 9443, configures Asgardeo Out-of-Band Key Manager,
# creates/maps InvoxWebApp, rewrites OpenAPI backend URLs dynamically for the target environment,
# and imports, deploys, publishes, and subscribes all 8 Invox APIs.
set -eu

APIM_BASE_URL="${APIM_BASE_URL:-https://127.0.0.1:9443}"
APIS_DIR="${INVOX_APIS_DIR:-/home/wso2carbon/invox-apis}"
APP_NAME="${INVOX_APP_NAME:-InvoxWebApp}"
GATEWAY_VHOST="${GATEWAY_VHOST:-localhost}"
GATEWAY_ENV="${GATEWAY_ENV:-Default}"
SUBSCRIPTION_POLICY="${SUBSCRIPTION_POLICY:-Unlimited}"
ASGARDEO_ORG="${ASGARDEO_ORG:-invox}"
ASGARDEO_CLIENT_ID="${ASGARDEO_CLIENT_ID:-}"

# Target backend base URLs (Docker Compose DNS or Azure Container Apps internal FQDNs)
TENANT_BACKEND_URL="${TENANT_BACKEND_URL:-http://tenant-service:8081}"
CUSTOMER_BACKEND_URL="${CUSTOMER_BACKEND_URL:-http://customer-service:8082}"
PRODUCT_BACKEND_URL="${PRODUCT_BACKEND_URL:-http://product-service:8083}"
INVOICE_BACKEND_URL="${INVOICE_BACKEND_URL:-http://invoice-service:8084}"
PAYMENT_BACKEND_URL="${PAYMENT_BACKEND_URL:-http://payment-service:8085}"
NOTIFICATION_BACKEND_URL="${NOTIFICATION_BACKEND_URL:-http://notification-pdf-service:8086}"

WSO2_USER="${WSO2_ADMIN_USER:-}"
WSO2_PASS="${WSO2_ADMIN_PASSWORD:-}"
if [ -z "${WSO2_USER}" ] || [ -z "${WSO2_PASS}" ]; then
    echo "[invox-bootstrap] ERROR: WSO2_ADMIN_USER and WSO2_ADMIN_PASSWORD must be provided via environment/secrets." >&2
    exit 1
fi

CURL_TLS=""
if [ "${ALLOW_SELF_SIGNED:-true}" = "true" ]; then
    CURL_TLS="-k"
fi

# Fail-loud HTTP wrapper: prints response body and exits non-zero if status is not 2xx
curl_api() {
    desc="$1"
    shift
    tmp_body="/tmp/invox-curl-body.$$"
    http_code=$(curl -sS ${CURL_TLS} -o "${tmp_body}" -w "%{http_code}" "$@" || echo "000")
    case "${http_code}" in
        200|201|202|204)
            cat "${tmp_body}"
            rm -f "${tmp_body}"
            return 0
            ;;
        *)
            echo "[invox-bootstrap] ERROR (${desc}): HTTP ${http_code}" >&2
            cat "${tmp_body}" >&2 || true
            echo "" >&2
            rm -f "${tmp_body}"
            exit 1
            ;;
    esac
}

echo "[invox-bootstrap] Waiting for WSO2 APIM DCR & Publisher webapps (${APIM_BASE_URL})..."
attempt=0
max_attempts=48
while [ "${attempt}" -lt "${max_attempts}" ]; do
    dcr_code=$(curl -sS ${CURL_TLS} -o /dev/null -w "%{http_code}" "${APIM_BASE_URL}/client-registration/v0.17/register" 2>/dev/null || echo "000")
    pub_code=$(curl -sS ${CURL_TLS} -o /dev/null -w "%{http_code}" "${APIM_BASE_URL}/api/am/publisher/v4/apis" 2>/dev/null || echo "000")
    # GET on DCR endpoint returns 405 Method Not Allowed (or 401) once the webapp is ready
    if { [ "${dcr_code}" = "401" ] || [ "${dcr_code}" = "405" ]; } && [ "${pub_code}" = "401" ]; then
        break
    fi
    attempt=$((attempt + 1))
    sleep 5
done

if [ "${attempt}" -ge "${max_attempts}" ]; then
    echo "[invox-bootstrap] ERROR: Timed out waiting for WSO2 APIM webapps on ${APIM_BASE_URL}" >&2
    exit 1
fi

# 1. Dynamic Client Registration (DCR) + OAuth2 management token
BASIC_AUTH=$(printf '%s:%s' "${WSO2_USER}" "${WSO2_PASS}" | base64 | tr -d '\n')
DCR_BODY=$(jq -n --arg owner "${WSO2_USER}" '{
    callbackUrl: "https://localhost",
    clientName: "invox_apim_bootstrap",
    owner: $owner,
    grantType: "client_credentials password refresh_token",
    saasApp: true
}')

DCR_RESP=$(curl_api "DCR register" -X POST \
    -H "Authorization: Basic ${BASIC_AUTH}" \
    -H "Content-Type: application/json" \
    -d "${DCR_BODY}" \
    "${APIM_BASE_URL}/client-registration/v0.17/register")

CLIENT_ID=$(printf '%s' "${DCR_RESP}" | jq -r '.clientId // empty')
CLIENT_SECRET=$(printf '%s' "${DCR_RESP}" | jq -r '.clientSecret // empty')
if [ -z "${CLIENT_ID}" ] || [ -z "${CLIENT_SECRET}" ]; then
    echo "[invox-bootstrap] ERROR: DCR response missing clientId/clientSecret." >&2
    exit 1
fi

CLIENT_BASIC=$(printf '%s:%s' "${CLIENT_ID}" "${CLIENT_SECRET}" | base64 | tr -d '\n')
SCOPES="apim:api_view apim:api_create apim:api_publish apim:subscribe apim:app_manage apim:api_manage apim:admin"

TOKEN_RESP=$(curl_api "OAuth2 admin token" -X POST \
    -H "Authorization: Basic ${CLIENT_BASIC}" \
    -H "Content-Type: application/x-www-form-urlencoded" \
    --data-urlencode "grant_type=password" \
    --data-urlencode "username=${WSO2_USER}" \
    --data-urlencode "password=${WSO2_PASS}" \
    --data-urlencode "scope=${SCOPES}" \
    "${APIM_BASE_URL}/oauth2/token")

ACCESS_TOKEN=$(printf '%s' "${TOKEN_RESP}" | jq -r '.access_token // empty')
if [ -z "${ACCESS_TOKEN}" ]; then
    echo "[invox-bootstrap] ERROR: Token response missing access_token." >&2
    exit 1
fi

# 2. Idempotently ensure Asgardeo Out-of-Band Key Manager exists (matching APIM 4.7.0 schema)
if [ -n "${ASGARDEO_ORG}" ]; then
    KM_LIST=$(curl_api "list key managers" \
        -H "Authorization: Bearer ${ACCESS_TOKEN}" \
        "${APIM_BASE_URL}/api/am/admin/v4/key-managers")
    KM_EXISTS=$(printf '%s' "${KM_LIST}" | jq -r '.list[]? | select(.name == "Asgardeo") | .id' | head -n 1)
    if [ -z "${KM_EXISTS}" ]; then
        KM_PAYLOAD=$(jq -n --arg org "${ASGARDEO_ORG}" '{
            name: "Asgardeo",
            displayName: "Asgardeo",
            type: "Asgardeo",
            description: "Asgardeo Free Tier OIDC Out-of-Band Key Manager",
            wellKnownEndpoint: ("https://api.asgardeo.io/t/" + $org + "/oauth2/token/.well-known/openid-configuration"),
            issuer: ("https://api.asgardeo.io/t/" + $org + "/oauth2/token"),
            consumerKeyClaim: "azp",
            scopesClaim: "scope",
            certificates: {
                type: "JWKS",
                value: ("https://api.asgardeo.io/t/" + $org + "/oauth2/jwks")
            },
            tokenValidation: [
                {
                    type: "JWT",
                    enable: true,
                    value: {
                        body: {}
                    }
                }
            ],
            additionalProperties: {
                org_name: $org,
                mgmt_client_id: "unused-oob",
                mgmt_client_secret: "unused-oob",
                APIM_GLOBAL_SCOPES: "unused-oob",
                asgardeo_api_resource_management_endpoint: ("https://api.asgardeo.io/t/" + $org + "/api/server/v1/api-resources"),
                asgardeo_roles_endpoint: ("https://api.asgardeo.io/t/" + $org + "/scim2/v2/Roles")
            },
            enableTokenGeneration: false,
            enableMapOAuthConsumerApps: true,
            enableOAuthAppCreation: false,
            enableTokenEncryption: false,
            enableTokenHashing: false,
            enabled: true,
            availableGrantTypes: ["authorization_code", "refresh_token"]
        }')
        curl_api "create Asgardeo Key Manager" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            -H "Content-Type: application/json" \
            -d "${KM_PAYLOAD}" \
            "${APIM_BASE_URL}/api/am/admin/v4/key-managers" >/dev/null
        echo "[invox-bootstrap] Created Key Manager: Asgardeo (org=${ASGARDEO_ORG})"
    else
        echo "[invox-bootstrap] Key Manager 'Asgardeo' already exists."
    fi
fi

# 3. Rewrite OpenAPI backend URLs into /tmp/invox-apis-rendered and publish all 8 APIs
WORK_DIR="/tmp/invox-apis-rendered"
rm -rf "${WORK_DIR}"
mkdir -p "${WORK_DIR}"

EXISTING_APIS=$(curl_api "list publisher APIs" \
    -H "Authorization: Bearer ${ACCESS_TOKEN}" \
    "${APIM_BASE_URL}/api/am/publisher/v4/apis?limit=100")

PUBLISHED_IDS=""

publish_api() {
    api_name="$1"
    yaml_file="$2"
    api_context="$3"
    backend_base="$4"
    backend_suffix="$5"

    backend_url="${backend_base%/}${backend_suffix}"
    src_yaml="${APIS_DIR}/${yaml_file}"
    dst_yaml="${WORK_DIR}/${yaml_file}"

    # Rewrite localhost:808X servers[].url and any x-wso2-production-endpoints dynamically
    sed -E \
        -e "s|http://localhost:8081|${TENANT_BACKEND_URL%/}|g" \
        -e "s|http://localhost:8082|${CUSTOMER_BACKEND_URL%/}|g" \
        -e "s|http://localhost:8083|${PRODUCT_BACKEND_URL%/}|g" \
        -e "s|http://localhost:8084|${INVOICE_BACKEND_URL%/}|g" \
        -e "s|http://localhost:8085|${PAYMENT_BACKEND_URL%/}|g" \
        -e "s|http://localhost:8086|${NOTIFICATION_BACKEND_URL%/}|g" \
        "${src_yaml}" > "${dst_yaml}"

    api_id=$(printf '%s' "${EXISTING_APIS}" | jq -r --arg n "${api_name}" --arg c "${api_context}" \
        '.list[]? | select(.name == $n or .context == $c) | .id' | head -n 1)

    if [ -z "${api_id}" ]; then
        add_props=$(jq -n \
            --arg name "${api_name}" \
            --arg ctx "${api_context}" \
            --arg policy "${SUBSCRIPTION_POLICY}" \
            --arg backend "${backend_url}" '{
                name: $name,
                context: $ctx,
                version: "1.0.0",
                isDefaultVersion: true,
                policies: [$policy],
                keyManagers: ["all"],
                securityScheme: ["oauth2", "oauth_basic_auth_api_key_mandatory"],
                endpointConfig: {
                    endpoint_type: "http",
                    production_endpoints: { url: $backend },
                    sandbox_endpoints: { url: $backend }
                }
            }')
        props_file="${WORK_DIR}/${api_name}.props.json"
        printf '%s' "${add_props}" > "${props_file}"

        created=$(curl_api "import ${api_name}" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            -F "file=@${dst_yaml}" \
            -F "additionalProperties=<${props_file}" \
            "${APIM_BASE_URL}/api/am/publisher/v4/apis/import-openapi")
        api_id=$(printf '%s' "${created}" | jq -r '.id // empty')
        if [ -z "${api_id}" ]; then
            echo "[invox-bootstrap] ERROR importing ${api_name}: missing id" >&2
            exit 1
        fi
        echo "[invox-bootstrap] Imported ${api_name} -> ${backend_url}"
    else
        echo "[invox-bootstrap] Exists ${api_name} (${api_id})"
    fi

    # Deploy revision if none deployed
    revs=$(curl_api "list revisions ${api_name}" \
        -H "Authorization: Bearer ${ACCESS_TOKEN}" \
        "${APIM_BASE_URL}/api/am/publisher/v4/apis/${api_id}/revisions")
    deployed=$(printf '%s' "${revs}" | jq -r '[.list[]? | select((.deploymentInfo | length) > 0)] | length')
    if [ "${deployed:-0}" = "0" ]; then
        rev_resp=$(curl_api "create revision ${api_name}" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            -H "Content-Type: application/json" \
            -d '{"description":"Invox automated bootstrap revision"}' \
            "${APIM_BASE_URL}/api/am/publisher/v4/apis/${api_id}/revisions")
        rev_id=$(printf '%s' "${rev_resp}" | jq -r '.id // empty')
        if [ -z "${rev_id}" ]; then
            echo "[invox-bootstrap] ERROR creating revision for ${api_name}: missing rev_id" >&2
            exit 1
        fi
        deploy_body=$(jq -n --arg env "${GATEWAY_ENV}" --arg vhost "${GATEWAY_VHOST}" \
            '[{ name: $env, vhost: $vhost, displayOnDevportal: true }]')
        curl_api "deploy revision ${api_name}" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            -H "Content-Type: application/json" \
            -d "${deploy_body}" \
            "${APIM_BASE_URL}/api/am/publisher/v4/apis/${api_id}/deploy-revision?revisionId=${rev_id}" >/dev/null
    fi

    # Publish API if not yet PUBLISHED
    detail=$(curl_api "get API ${api_name}" \
        -H "Authorization: Bearer ${ACCESS_TOKEN}" \
        "${APIM_BASE_URL}/api/am/publisher/v4/apis/${api_id}")
    status=$(printf '%s' "${detail}" | jq -r '.lifeCycleStatus // empty')
    if [ "${status}" != "PUBLISHED" ]; then
        curl_api "publish ${api_name}" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            "${APIM_BASE_URL}/api/am/publisher/v4/apis/change-lifecycle?apiId=${api_id}&action=Publish" >/dev/null
    fi

    PUBLISHED_IDS="${PUBLISHED_IDS} ${api_id}"
}

publish_api "InvoxTenantAPI"       "tenant-api.yaml"       "/api/v1/tenants"       "${TENANT_BACKEND_URL}"       "/api/v1/tenants"
publish_api "InvoxAdminAPI"        "admin-api.yaml"        "/api/v1/admin"         "${TENANT_BACKEND_URL}"       "/api/v1/admin"
publish_api "InvoxCustomerAPI"     "customer-api.yaml"     "/api/v1/customers"     "${CUSTOMER_BACKEND_URL}"     "/api/v1/customers"
publish_api "InvoxProductAPI"      "product-api.yaml"      "/api/v1/products"      "${PRODUCT_BACKEND_URL}"      "/api/v1/products"
publish_api "InvoxInvoiceAPI"      "invoice-api.yaml"      "/api/v1/invoices"      "${INVOICE_BACKEND_URL}"      "/api/v1/invoices"
publish_api "InvoxPaymentAPI"      "payment-api.yaml"      "/api/v1/payments"      "${PAYMENT_BACKEND_URL}"      "/api/v1/payments"
publish_api "InvoxInvoicePdfAPI"   "invoice-pdf-api.yaml"  "/api/v1/invoice-pdf"   "${NOTIFICATION_BACKEND_URL}" "/api/v1/invoices"
publish_api "InvoxNotificationAPI" "notification-api.yaml" "/api/v1/notifications" "${NOTIFICATION_BACKEND_URL}" "/api/v1/notifications"

# 4. Ensure DevPortal application exists, map Asgardeo SPA consumer key, and subscribe all 8 APIs
APPS_RESP=$(curl_api "list devportal apps" \
    -H "Authorization: Bearer ${ACCESS_TOKEN}" \
    "${APIM_BASE_URL}/api/am/devportal/v3/applications?query=${APP_NAME}")
APP_ID=$(printf '%s' "${APPS_RESP}" | jq -r --arg n "${APP_NAME}" '.list[]? | select(.name == $n) | .applicationId' | head -n 1)

if [ -z "${APP_ID}" ]; then
    APP_BODY=$(jq -n --arg name "${APP_NAME}" '{
        name: $name,
        throttlingPolicy: "Unlimited",
        description: "Invox React SPA Out-of-Band application",
        tokenType: "JWT"
    }')
    APP_CREATED=$(curl_api "create devportal app ${APP_NAME}" -X POST \
        -H "Authorization: Bearer ${ACCESS_TOKEN}" \
        -H "Content-Type: application/json" \
        -d "${APP_BODY}" \
        "${APIM_BASE_URL}/api/am/devportal/v3/applications")
    APP_ID=$(printf '%s' "${APP_CREATED}" | jq -r '.applicationId // empty')
    if [ -z "${APP_ID}" ]; then
        echo "[invox-bootstrap] ERROR: Failed resolving applicationId for '${APP_NAME}'." >&2
        exit 1
    fi
    echo "[invox-bootstrap] Created DevPortal application '${APP_NAME}' (${APP_ID})"
fi

if [ -n "${ASGARDEO_CLIENT_ID}" ]; then
    EXISTING_KEYS=$(curl_api "list oauth keys" \
        -H "Authorization: Bearer ${ACCESS_TOKEN}" \
        "${APIM_BASE_URL}/api/am/devportal/v3/applications/${APP_ID}/oauth-keys")
    HAS_KEY=$(printf '%s' "${EXISTING_KEYS}" | jq -r --arg ck "${ASGARDEO_CLIENT_ID}" \
        '.list[]? | select(.consumerKey == $ck) | .keyMappingId' | head -n 1)
    if [ -z "${HAS_KEY}" ]; then
        MAP_BODY=$(jq -n --arg ck "${ASGARDEO_CLIENT_ID}" '{
            consumerKey: $ck,
            consumerSecret: "",
            keyManager: "Asgardeo",
            keyType: "PRODUCTION"
        }')
        curl_api "map Asgardeo SPA client ID" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            -H "Content-Type: application/json" \
            -d "${MAP_BODY}" \
            "${APIM_BASE_URL}/api/am/devportal/v3/applications/${APP_ID}/map-keys" >/dev/null
        echo "[invox-bootstrap] Mapped Asgardeo SPA client ID to ${APP_NAME}."
    fi
fi

SUBS_RESP=$(curl_api "list subscriptions" \
    -H "Authorization: Bearer ${ACCESS_TOKEN}" \
    "${APIM_BASE_URL}/api/am/devportal/v3/subscriptions?applicationId=${APP_ID}&limit=100")

for api_id in ${PUBLISHED_IDS}; do
    already=$(printf '%s' "${SUBS_RESP}" | jq -r --arg id "${api_id}" '.list[]? | select(.apiId == $id) | .subscriptionId' | head -n 1)
    if [ -z "${already}" ]; then
        sub_body=$(jq -n --arg app "${APP_ID}" --arg api "${api_id}" --arg pol "${SUBSCRIPTION_POLICY}" '{
            applicationId: $app,
            apiId: $api,
            throttlingPolicy: $pol
        }')
        curl_api "subscribe ${APP_NAME} -> ${api_id}" -X POST \
            -H "Authorization: Bearer ${ACCESS_TOKEN}" \
            -H "Content-Type: application/json" \
            -d "${sub_body}" \
            "${APIM_BASE_URL}/api/am/devportal/v3/subscriptions" >/dev/null
    fi
done

echo "[invox-bootstrap] All 8 Invox APIs imported, deployed, published, and subscribed cleanly."
