ALTER TABLE refunds
    ADD COLUMN return_request_id UUID REFERENCES return_requests(id) ON DELETE RESTRICT;

CREATE INDEX idx_refunds_return_request ON refunds(return_request_id);
