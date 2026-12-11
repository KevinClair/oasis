<script setup lang="ts">
import { computed } from 'vue';
import { $t } from '@/locales';

defineOptions({
  name: 'RuntimeStatus'
});

const props = defineProps<{
  overview: Api.Home.HomeOverview;
}>();

const items = computed<{ key: string; label: string; value: string | number; color: string }[]>(() => {
  const o = props.overview;
  return [
    {
      key: 'running',
      label: $t('page.home.runningCount'),
      value: o.runningCount,
      color: o.runningCount > 0 ? '#d03050' : '#2080f0'
    },
    {
      key: 'queuePending',
      label: $t('page.home.queuePendingCount'),
      value: o.queuePendingCount,
      color: o.queuePendingCount > 0 ? '#f0a020' : '#2080f0'
    },
    {
      key: 'alarm',
      label: $t('page.home.todayAlarmCount'),
      value: o.todayAlarmCount,
      color: o.todayAlarmCount > 0 ? '#d03050' : '#2080f0'
    },
    {
      key: 'scheduler',
      label: $t('page.home.schedulerNodes'),
      value: `${o.schedulerOnlineCount}/${o.schedulerTotalCount}`,
      color: o.schedulerTotalCount > 0 && o.schedulerOnlineCount === o.schedulerTotalCount ? '#18a058' : '#f0a020'
    },
    {
      key: 'executor',
      label: $t('page.home.executorNodes'),
      value: `${o.executorOnlineCount}/${o.executorTotalCount}`,
      color: o.executorTotalCount > 0 && o.executorOnlineCount === o.executorTotalCount ? '#18a058' : '#f0a020'
    }
  ];
});
</script>

<template>
  <NCard :bordered="false" class="card-wrapper">
    <NGrid :cols="5" responsive="screen" item-responsive>
      <NGi v-for="item in items" :key="item.key" span="5 s:5 m:1">
        <div class="px-12px py-4px">
          <div class="text-13px color-#8b8b8b">{{ item.label }}</div>
          <div class="mt-4px text-18px font-semibold" :style="{ color: item.color }">
            {{ item.value }}
          </div>
        </div>
      </NGi>
    </NGrid>
  </NCard>
</template>

<style scoped></style>
