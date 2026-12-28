# ---------------------------------------------------------------------------
# Optional Route 53 records for the custom domain (S10-BE3.1).
#
# The ACM certificate still lives in us-east-1 (CloudFront requires it);
# docs/DEPLOYMENT.md records how to request and validate it. Once
# domain_aliases and route53_zone_id are set, these alias records point every
# name at the distribution without a manual CNAME step.
# ---------------------------------------------------------------------------

resource "aws_route53_record" "site_a" {
  count = var.route53_zone_id == null ? 0 : length(var.domain_aliases)

  zone_id = var.route53_zone_id
  name    = var.domain_aliases[count.index]
  type    = "A"

  alias {
    name                   = aws_cloudfront_distribution.main.domain_name
    zone_id                = aws_cloudfront_distribution.main.hosted_zone_id
    evaluate_target_health = false
  }
}

resource "aws_route53_record" "site_aaaa" {
  count = var.route53_zone_id == null ? 0 : length(var.domain_aliases)

  zone_id = var.route53_zone_id
  name    = var.domain_aliases[count.index]
  type    = "AAAA"

  alias {
    name                   = aws_cloudfront_distribution.main.domain_name
    zone_id                = aws_cloudfront_distribution.main.hosted_zone_id
    evaluate_target_health = false
  }
}
