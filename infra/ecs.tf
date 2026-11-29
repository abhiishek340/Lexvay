resource "aws_ecs_cluster" "main" {
  name = local.name

  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

resource "aws_cloudwatch_log_group" "backend" {
  name              = "/${var.project}/${var.environment}/backend"
  retention_in_days = var.log_retention_days
}

resource "aws_ecs_task_definition" "backend" {
  family                   = "${local.name}-backend"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.backend_cpu
  memory                   = var.backend_memory
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = var.backend_cpu_architecture
  }

  container_definitions = jsonencode([
    {
      name      = "backend"
      image     = var.backend_image
      essential = true

      portMappings = [{ containerPort = var.backend_port, protocol = "tcp" }]

      environment = [
        { name = "LEXVAY_PORT", value = tostring(var.backend_port) },
        { name = "LEXVAY_DB_URL", value = "jdbc:postgresql://${aws_db_instance.main.address}:${aws_db_instance.main.port}/${local.db_name}?sslmode=require" },
        { name = "LEXVAY_DB_APP_USER", value = local.db_app_user },
        { name = "LEXVAY_FILESTORE", value = "s3" },
        { name = "LEXVAY_S3_BUCKET", value = aws_s3_bucket.files.bucket },
        { name = "LEXVAY_LLM_PROVIDER", value = "anthropic" },
        { name = "LEXVAY_LLM_MODEL", value = var.llm_model },
        { name = "LEXVAY_LLM_EFFORT", value = var.llm_effort },
        { name = "LEXVAY_LLM_PAID_APPROVED", value = tostring(var.llm_paid_approved) },
        { name = "LEXVAY_LLM_MONTHLY_BUDGET_USD", value = tostring(var.llm_monthly_budget_usd) },
        { name = "LEXVAY_LLM_RATES", value = var.llm_rates },
      ]

      secrets = [
        { name = "LEXVAY_DB_APP_PASSWORD", valueFrom = "${aws_secretsmanager_secret.database.arn}:app_password::" },
        { name = "ANTHROPIC_API_KEY", valueFrom = aws_secretsmanager_secret.anthropic.arn },
      ]

      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.backend.name
          "awslogs-region"        = var.region
          "awslogs-stream-prefix" = "backend"
        }
      }
    }
  ])

  # The secret values must exist before a task can start.
  depends_on = [aws_secretsmanager_secret_version.database]
}

# The migration step (SEC-5, D-792): the same image run once with the argument `migrate`, before a new image reaches the service.
# It is the only task that receives the schema owner's password. Run it with
#   aws ecs run-task --cluster <ecs_cluster_name> --launch-type FARGATE --task-definition <migrate_task_definition_arn> \
#     --network-configuration "awsvpcConfiguration={subnets=[<private subnets>],securityGroups=[<backend security group>]}"
# and wait for exit code 0; the service validates the schema when it starts and refuses to start on a missing migration.
resource "aws_ecs_task_definition" "migrate" {
  family                   = "${local.name}-migrate"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.backend_cpu
  memory                   = var.backend_memory
  execution_role_arn       = aws_iam_role.migrate_execution.arn
  task_role_arn            = aws_iam_role.migrate_task.arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = var.backend_cpu_architecture
  }

  container_definitions = jsonencode([
    {
      name      = "migrate"
      image     = var.backend_image
      essential = true
      command   = ["migrate"]

      environment = [
        { name = "LEXVAY_DB_URL", value = "jdbc:postgresql://${aws_db_instance.main.address}:${aws_db_instance.main.port}/${local.db_name}?sslmode=require" },
        { name = "LEXVAY_DB_OWNER_USER", value = local.db_owner_user },
        { name = "LEXVAY_DB_APP_USER", value = local.db_app_user },
      ]

      secrets = [
        { name = "LEXVAY_DB_OWNER_PASSWORD", valueFrom = "${aws_secretsmanager_secret.database_owner.arn}:owner_password::" },
      ]

      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.backend.name
          "awslogs-region"        = var.region
          "awslogs-stream-prefix" = "migrate"
        }
      }
    }
  ])

  depends_on = [aws_secretsmanager_secret_version.database_owner]
}

resource "aws_ecs_service" "backend" {
  name            = "backend"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.backend.arn
  desired_count   = var.backend_desired_count
  launch_type     = "FARGATE"

  propagate_tags = "SERVICE"

  # The service only validates the schema at start-up (the migration task applied it), but a cold JVM still needs time.
  health_check_grace_period_seconds = 180

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = aws_subnet.private[*].id
    security_groups  = [aws_security_group.backend.id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = aws_lb_target_group.backend.arn
    container_name   = "backend"
    container_port   = var.backend_port
  }

  depends_on = [aws_lb_listener_rule.from_cloudfront]
}
