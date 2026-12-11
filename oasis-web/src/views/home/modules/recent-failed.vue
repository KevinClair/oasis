<script setup lang="ts">
import { useRouterPush } from '@/hooks/common/router';
import { $t } from '@/locales';

defineOptions({
  name: 'RecentFailed'
});

defineProps<{
  jobs: Api.Home.RecentFailedJob[];
}>();

const { routerPush } = useRouterPush();

function formatTime(ms: number) {
  const date = new Date(ms);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`;
}

function statusType(status: string): 'error' | 'warning' {
  return status === 'FAILED' ? 'error' : 'warning';
}

function openLog(fireLogId: number) {
  routerPush({ name: 'schedule_log', query: { logId: fireLogId } });
}
</script>

<template>
  <NEmpty v-if="!jobs.length" :description="$t('page.home.noRecentFailed')" class="py-32px" />
  <div v-else class="flex flex-col gap-12px">
    <div
      v-for="job in jobs"
      :key="job.fireLogId"
      class="cursor-pointer rounded-6px bg-#f7f7f7 p-12px transition-colors hover:bg-#ececec"
      @click="openLog(job.fireLogId)"
    >
      <div class="flex-y-center justify-between">
        <span class="truncate text-14px font-medium">{{ job.jobName }}</span>
        <NTag :type="statusType(job.status)" size="small" round :bordered="false">{{ job.status }}</NTag>
      </div>
      <div class="mt-6px text-12px color-#8b8b8b">
        {{ $t('page.home.triggerTime') }}：{{ formatTime(job.triggerTime) }}
      </div>
      <div v-if="job.errorMessage" class="mt-2px truncate text-12px color-#d03050">
        {{ $t('page.home.errorMessage') }}：{{ job.errorMessage }}
      </div>
    </div>
  </div>
</template>

<style scoped></style>
