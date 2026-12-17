-- 扩展接口模板支持多 RESTful 接口工作流编排与槽位交互小组件配置

ALTER TABLE ai_api_template
    ADD COLUMN workflow_steps_json JSONB NOT NULL DEFAULT '[]'::jsonb;

ALTER TABLE ai_api_template_slot
    ADD COLUMN widget_config_json JSONB;
