--
-- Licensed to the Apache Software Foundation (ASF) under one
-- or more contributor license agreements. See the NOTICE file
-- distributed with this work for additional information
-- regarding copyright ownership. The ASF licenses this file
-- to you under the Apache License, Version 2.0 (the
-- "License"); you may not use this file except in compliance
-- with the License. You may obtain a copy of the License at
--
-- http://www.apache.org/licenses/LICENSE-2.0
--
-- Unless required by applicable law or agreed to in writing,
-- software distributed under the License is distributed on an
-- "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
-- KIND, either express or implied. See the License for the
-- specific language governing permissions and limitations
-- under the License.
--

-- One row per repayment where the officer chose to collect only part of the
-- outstanding penalties. Doubles as the history of deferrals and as the input
-- used when transactions are re-processed.
CREATE TABLE `m_loan_transaction_penalty_deferral` (
  `loan_transaction_id`         BIGINT         NOT NULL,
  `loan_id`                     BIGINT         NOT NULL,
  `penalty_amount_to_collect`   DECIMAL(19,6)  NOT NULL,
  `penalty_outstanding_before`  DECIMAL(19,6)  NOT NULL,
  `deferred_amount`             DECIMAL(19,6)  NOT NULL,
  `deferred_by_user_id`         BIGINT         NULL,
  `deferred_on`                 DATETIME       NOT NULL,
  PRIMARY KEY (`loan_transaction_id`),
  KEY `idx_penalty_deferral_loan` (`loan_id`)
);

INSERT INTO `m_permission` (`grouping`, `code`, `entity_name`, `action_name`, `can_maker_checker`)
VALUES ('transaction_loan', 'DEFERPENALTY_LOAN', 'LOAN', 'DEFERPENALTY', 0);
