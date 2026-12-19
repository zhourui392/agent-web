# agent-web Prometheus monitoring

This directory contains Prometheus alert rules for metrics exported from the loopback-only Spring
Boot management socket (`127.0.0.1:18093/actuator/prometheus` by default):

- `native-diagnosis-alerts.yml`: NATIVE diagnosis readiness and execution alerts.

Production Prometheus must load this file, or translate the same expressions to the selected
monitoring platform. A typical Prometheus configuration contains:

```yaml
rule_files:
  - /etc/prometheus/rules/native-diagnosis-alerts.yml
```

Keep the management port inaccessible from the public reverse proxy. Route `critical` and
`warning` alerts to an owned receiver. A deployment is not production-ready until the collector
target is `UP`, Prometheus has loaded the rule group, and an explicitly arranged test alert has
reached the receiver.
