FROM node:22-alpine
RUN apk add --no-cache openssl tzdata
ENV TZ=Asia/Seoul
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev --no-audit --no-fund
COPY . .
CMD ["node", "server.js"]
