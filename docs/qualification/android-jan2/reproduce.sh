#!/usr/bin/env bash
# Run from the repository root on a prepared Linux Android build host under its exclusive lock.
set -euo pipefail
umask 077
dest=${1:?Supply a new absolute path outside the repository}
[[ $dest == /* && ! -e $dest && ! -L $dest ]]
mkdir "$dest"
tree=$(git merge-tree --write-tree 12959c35e46512193a781d67c289a409609b9638 180b5fa8b548f8045024fd870b67267fe83d7c69)
test "$tree" = 807c35fb7596392035cb758d94f015f5f1c9b15c
mkdir "$dest/src" "$dest/images"
git archive "$tree" | tar -xC "$dest/src"
echo "$tree" > "$dest/tree"
cd "$dest/src"
test ! -e app/build
(cd docs/qualification/combined/h && grep -E '  (add[.]gradle|extra/PairedReselectTest[.]kt)$' harness.sha256 | sha256sum -c -)
export INVOICE_PROOF="$dest/images"
export JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:-TieredCompilation -XX:CICompilerCount=1 -Xss512k"
export GRADLE_OPTS='-Xmx512m -Dorg.gradle.daemon=false'
args=()
for test in \
  ExampleUnitTest.checkoutTenderAndCompletion_exactLargerShortfallCreditAndRetry_behaveTruthfully \
  AssistantComposeTest.historyArabic \
  AssistantComposeTest.historyEnglish \
  CustomerHistoryTest \
  AssistantClarificationTest \
  AssistantStatementTest \
  AssistantSharingTest \
  AssistantAliasTest \
  AssistantProfileTest \
  AssistantHttpTest \
  NativeVisualEvidenceTest.narrowStatementKeepsLongBalancesAndCreditReadableAtDoubleText \
  PartialSaleTest \
  ExampleUnitTest.customerDebtAlert_preservesBalanceAndPosts \
  MerchantCheckoutPrecisionAndSafetyRegressionTest.debtAlert_exactCentDoesNotBlock \
  MerchantCheckoutTest.creditSale_requiresAssignedCustomer_andAllowsOverAlert \
  ReviewFindingsResolutionTest.testFinding4_configuredAlertWithUnknownBalanceDoesNotInventProjection \
  AssistantHttpTest.uploadUsesSeparateOneShotBinaryTransport \
  OutboxTransactionRollbackTest \
  OutboxIdempotencyAndConflictTest \
  OutboxTenantIsolationTest \
  OutboxV2DurableStorageTest \
  "AssistantHttpTest.*hoto*" \
  InvoicePreparationTest \
  AssistantInvoicePhotoTest \
  AssistantPostingTest \
  AssistantComposeTest.creditReviewNamesBothWarningsAndOffersNoRevision \
  AssistantComposeTest.arabicReceiptConfirmsFullDeliveryWithNoPayment \
  AssistantComposeTest.sameName\* \
  SaleCodesTest \
  OutboxMigrationTest \
  OutboxDurabilityReopenTest \
  ProductionOfflineSaleTest \
  ProductionSaleRecoveryTest \
  PaymentOperationDurabilityAndRecoveryTest \
  AssistantRecoveryTest \
  OutboxHealthGateTest \
  EncryptedOutboxTest \
  OutboxAuthDenialPreservationTest \
  OutboxClaimCasAndStaleRecoveryTest; do
    args+=(--tests "*$test")
done
date -u
taskset -c 0,1 ./gradlew -I "$PWD/docs/qualification/combined/h/add.gradle" --offline --no-build-cache --no-daemon --no-configuration-cache --no-watch-fs --max-workers=1 -Dorg.gradle.parallel=false '-Dorg.gradle.jvmargs=-Xmx1536m -XX:ActiveProcessorCount=1 -XX:+UseSerialGC -XX:-TieredCompilation -XX:CICompilerCount=1 -Xss512k -Dfile.encoding=UTF-8' -Pkotlin.compiler.execution.strategy=in-process -Psmalltrader.lowThreadTests=true :app:testDebugUnitTest "${args[@]}"
