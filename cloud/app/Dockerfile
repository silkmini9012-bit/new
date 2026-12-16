FROM tesla/vehicle-command:latest AS vc
FROM node:22-alpine
RUN apk add --no-cache openssl tzdata
ENV TZ=Asia/Seoul
# 테슬라 공식 서명 도구 (사용자 키로 차량 설정에 서명)
COPY --from=vc /usr/local/bin/tesla-jws /usr/local/bin/tesla-jws
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev --no-audit --no-fund
COPY . .
CMD ["node", "server.js"]
