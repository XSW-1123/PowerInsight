# 前端镜像：Node 构建 + Nginx 托管
FROM node:20-alpine AS build
WORKDIR /app
# 拷贝 lock 文件并使用 npm ci，保证依赖可复现安装
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:1.27-alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]