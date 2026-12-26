-- Local development only: the demo app user must also create the agent,
-- assist, ops and lowcode schemas when Flyway runs V1/V2.
GRANT ALL PRIVILEGES ON *.* TO 'loom'@'%';
FLUSH PRIVILEGES;
