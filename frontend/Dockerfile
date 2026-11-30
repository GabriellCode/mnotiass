FROM node:22-alpine
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev --no-audit --no-fund
COPY server.js ./
COPY public ./public

RUN addgroup -S nodeapp && adduser -S nodeapp -G nodeapp && chown -R nodeapp:nodeapp /app
USER nodeapp

EXPOSE 3000
ENV PORT=3000
ENV BACKEND_URL=http://backend:8080
CMD ["node", "server.js"]
