/**
 * Adapters over merchant-api's only piece of state: the shared Redis idempotency store. No
 * relational database - see SPEC.md's architecture notes on merchant-api being stateless otherwise.
 */
package com.portfolio.merchantapi.repository;
