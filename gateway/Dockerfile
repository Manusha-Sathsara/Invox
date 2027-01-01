# Hardened WSO2 API Manager 4.7.0 image for Invox (Docker Compose & Azure Container Apps).
# Uses standard Linux APIM ports: 8280 (HTTP gateway), 8243 (HTTPS gateway), 9443 (private management).
# On Azure Container Apps, expose ONLY port 8280 externally behind ACA TLS; keep 9443 private.

FROM wso2/wso2am:4.7.0

USER root

# Install jq + curl cleanly regardless of Debian/Ubuntu or Alpine base
RUN if command -v apt-get >/dev/null 2>&1; then \
      apt-get update && apt-get install -y --no-install-recommends jq curl && rm -rf /var/lib/apt/lists/*; \
    elif command -v apk >/dev/null 2>&1; then \
      apk add --no-cache jq curl; \
    fi

# Bundle all 8 OpenAPI specs and Invox wrapper/bootstrap scripts (NEVER overwrite base docker-entrypoint.sh)
COPY apis/ /home/wso2carbon/invox-apis/
COPY invox-entrypoint.sh /home/wso2carbon/invox-entrypoint.sh
COPY bootstrap-apim.sh /home/wso2carbon/bootstrap-apim.sh

RUN sed -i 's/\r$//' /home/wso2carbon/invox-entrypoint.sh /home/wso2carbon/bootstrap-apim.sh && \
    chmod 755 /home/wso2carbon/invox-entrypoint.sh /home/wso2carbon/bootstrap-apim.sh && \
    chown -R wso2carbon:wso2 /home/wso2carbon/invox-apis /home/wso2carbon/invox-entrypoint.sh /home/wso2carbon/bootstrap-apim.sh

USER 10001:10001

# Default strict local CORS (override with https://invox-orpin.vercel.app in production; '*' is rejected)
ENV CORS_ALLOWED_ORIGINS="http://localhost:5173,https://localhost:9443" \
    INVOX_AUTO_BOOTSTRAP="false" \
    JVM_MEM_OPTS="-Xms512m -Xmx1536m"

EXPOSE 8280 8243 9443

ENTRYPOINT ["/home/wso2carbon/invox-entrypoint.sh"]
