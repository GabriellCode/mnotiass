FROM node:22-alpine
WORKDIR /app
COPY run-suite.mjs ./
RUN mkdir -p /app/results
CMD ["node", "run-suite.mjs"]
