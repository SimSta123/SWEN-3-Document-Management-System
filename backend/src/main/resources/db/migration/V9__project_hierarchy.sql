ALTER TABLE projects ADD COLUMN parent_id BIGINT;
ALTER TABLE projects ADD CONSTRAINT uq_projects_owner_id UNIQUE (owner_id, id);
ALTER TABLE projects ADD CONSTRAINT fk_projects_parent
    FOREIGN KEY (owner_id, parent_id) REFERENCES projects(owner_id, id);
ALTER TABLE projects ADD CONSTRAINT ck_projects_parent CHECK (parent_id <> id);
CREATE INDEX idx_projects_parent ON projects(owner_id, parent_id);
