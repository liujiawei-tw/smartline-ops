ARG FUXA_BASE_IMAGE=frangoteam/fuxa:1.3.6@sha256:c7dcc01167ff43a141334a97ec46191653d9b1b74472703280ae7e05514e33ff
FROM ${FUXA_BASE_IMAGE}

WORKDIR /usr/src/app/FUXA/server

# FUXA 官方依賴與管理介面保持原樣，只加入本專案的安全啟動器及可匯入產物。
COPY industrial/fuxa/ /opt/smartline-ops/fuxa/

CMD ["node", "/opt/smartline-ops/fuxa/start.cjs"]
