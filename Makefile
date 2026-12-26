SHELL := /bin/bash
.DEFAULT_GOAL := help

.PHONY: help verify backend-test frontend-build contracts-check check-compose up demo seed logs ps down reset clean

help: ## 显示可用命令
	@awk 'BEGIN {FS = ":.*## "} /^[a-zA-Z0-9_-]+:.*## / {printf "  \033[36m%-16s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)

verify: ## 一条命令：Gradle clean build + console build + contracts gate + Compose 配置校验
	node scripts/verify.mjs

backend-test: ## 只跑后端 Gradle 测试
	cd services/control && ./gradlew test

frontend-build: ## 安装前端依赖并执行生产构建
	cd apps/console && npm ci && npm run build

contracts-check: ## 校验 IR JSON Schema、生成客户端类型与契约差异
	cd contracts && npm ci && npm run verify

check-compose: ## 只校验 docker-compose.yml 配置
	docker compose config --quiet

up: ## 构建并后台启动 MySQL + control + console，等待服务健康
	docker compose up --build -d --wait

demo: up seed ## 一条命令：启动本地栈并导入演示数据
	@echo "console: http://localhost:3000"
	@echo "studio : http://localhost:3000/projects/019b1000-0000-7000-8000-000000000001/studio"

seed: ## 导入演示数据（需先 make up）
	docker compose exec -T mysql mysql -uroot -proot control < db/seed/demo.sql

logs: ## 跟踪控制面和前端日志
	docker compose logs -f --tail=200 control console

ps: ## 查看 Compose 服务状态
	docker compose ps

down: ## 停止服务，保留 MySQL 数据卷
	docker compose down

reset: ## 停止服务并删除数据卷（会清空本地 MySQL）
	docker compose down -v

clean: ## 删除构建产物和前端依赖
	cd services/control && ./gradlew clean
	rm -rf apps/console/.next apps/console/node_modules apps/console/tsconfig.tsbuildinfo
