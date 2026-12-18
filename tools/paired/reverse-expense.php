<?php

declare(strict_types=1);

use App\Actions\Expenses\ReverseExpenseAction;
use App\Models\Company;
use App\Models\CompanyUser;
use App\Models\Expense;
use App\Models\User;
use App\Support\Tenancy\CompanyContext;

if (PHP_SAPI !== 'cli') {
    exit(1);
}
require __DIR__.'/boot.php';

$handoff = json_decode(file_get_contents(getenv('PAIRED_PRIVATE_DIR').'/handoff.json'), true, flags: JSON_THROW_ON_ERROR);
$company = Company::where('public_id', $handoff['fixtures'][0]['company'])->sole();
$owner = User::findOrFail(CompanyUser::where('company_id', $company->id)->where('is_owner', true)->sole()->user_id);
auth()->setUser($owner);
app(CompanyContext::class)->setCompany($company, $owner);
$expense = Expense::where('company_id', $company->id)->where('description', 'Water bill')->sole();
if (! app(ReverseExpenseAction::class)->execute($expense, $owner, 'Paired correction')->isReversed()) {
    throw new RuntimeException('Paired expense reversal failed.');
}
