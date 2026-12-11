<script setup lang="ts">
import { computed } from 'vue';
import { $t } from '@/locales';

defineOptions({
  name: 'OverviewStats'
});

const props = defineProps<{
  overview: Api.Home.HomeOverview;
}>();

const successRate = computed(() => {
  const { todaySuccessCount, todayTriggerCount } = props.overview;
  if (!todayTriggerCount) {
    return 0;
  }
  return Math.round((todaySuccessCount / todayTriggerCount) * 1000) / 10;
});

const cards = computed(() => [
  {
    key: 'totalJobs',
    label: $t('page.home.totalJobs'),
    value: props.overview.totalJobs,
    color: '#2080f0',
    suffix: ''
  },
  {
    key: 'enabledJobs',
    label: $t('page.home.enabledJobs'),
    value: props.overview.enabledJobs,
    color: '#18a058',
    suffix: ''
  },
  {
    key: 'todayTriggerCount',
    label: $t('page.home.todayTriggerCount'),
    value: props.overview.todayTriggerCount,
    color: '#f0a020',
    suffix: ''
  },
  {
    key: 'todaySuccessCount',
    label: $t('page.home.todaySuccessCount'),
    value: props.overview.todaySuccessCount,
    color: '#8e9dff',
    suffix: `${successRate.value}%`
  }
]);
</script>

<template>
  <NGrid :x-gap="16" :y-gap="16" cols="s:2 m:4" responsive="screen" item-responsive>
    <NGi v-for="card in cards" :key="card.key" span="2 s:1 m:1">
      <NCard :bordered="false" class="card-wrapper">
        <div class="flex-col">
          <div class="text-14px color-#8b8b8b">{{ card.label }}</div>
          <div class="mt-8px flex items-baseline gap-6px">
            <NNumberAnimation
              class="text-28px font-bold"
              :from="0"
              :to="card.value"
              :duration="600"
              show-separator
              :style="{ color: card.color }"
            />
            <span v-if="card.suffix" class="text-13px color-#a1a1a1">
              {{ $t('page.home.successRate') }} {{ card.suffix }}
            </span>
          </div>
        </div>
      </NCard>
    </NGi>
  </NGrid>
</template>

<style scoped></style>
