<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { fetchGetHomeOverview, fetchGetLatestAnnouncement } from '@/service/api';
import { useAppStore } from '@/store/modules/app';
import OverviewStats from './modules/overview-stats.vue';
import RuntimeStatus from './modules/runtime-status.vue';
import TriggerTrendChart from './modules/trigger-trend-chart.vue';
import RecentFailed from './modules/recent-failed.vue';

const appStore = useAppStore();

const gap = computed(() => (appStore.isMobile ? 0 : 16));

// 调度运行概览
const overview = ref<Api.Home.HomeOverview | null>(null);
const overviewLoading = ref(false);

// 最新公告
const latestAnnouncement = ref<Api.SystemManage.Announcement | null>(null);
const announcementLoading = ref(false);

// 获取调度运行概览
async function getHomeOverview() {
  overviewLoading.value = true;
  try {
    const { data } = await fetchGetHomeOverview();
    overview.value = data || null;
  } finally {
    overviewLoading.value = false;
  }
}

// 获取最新公告
async function getLatestAnnouncement() {
  announcementLoading.value = true;
  try {
    const { data } = await fetchGetLatestAnnouncement();
    latestAnnouncement.value = data || null;
  } finally {
    announcementLoading.value = false;
  }
}

// 根据公告类型获取Alert类型
const alertType = computed(() => {
  if (!latestAnnouncement.value) return 'info';

  const typeMap: Record<Api.SystemManage.AnnouncementType, 'success' | 'warning' | 'error' | 'info'> = {
    normal: 'success',
    warning: 'warning',
    important: 'error'
  };

  return typeMap[latestAnnouncement.value.type] || 'info';
});

onMounted(() => {
  getHomeOverview();
  getLatestAnnouncement();
});
</script>

<template>
  <NSpace vertical :size="16">
    <NAlert v-if="latestAnnouncement" :title="latestAnnouncement.title" :type="alertType" closable>
      <div v-html="latestAnnouncement.content"></div>
    </NAlert>
    <NAlert v-else-if="!announcementLoading" :title="$t('common.tip')" type="info">
      {{ $t('page.home.branchDesc') }}
    </NAlert>
    <NSpin :show="overviewLoading">
      <NSpace v-if="overview" vertical :size="16">
        <OverviewStats :overview="overview" />
        <RuntimeStatus :overview="overview" />
        <NGrid :x-gap="gap" :y-gap="16" responsive="screen" cols="24" item-responsive>
          <NGi span="24 s:24 m:15">
            <NCard :bordered="false" class="card-wrapper" :title="$t('page.home.triggerTrend')">
              <TriggerTrendChart :points="overview.triggerTrend" />
            </NCard>
          </NGi>
          <NGi span="24 s:24 m:9">
            <NCard :bordered="false" class="card-wrapper" :title="$t('page.home.recentFailedJobs')">
              <RecentFailed :jobs="overview.recentFailedJobs" />
            </NCard>
          </NGi>
        </NGrid>
      </NSpace>
    </NSpin>
  </NSpace>
</template>

<style scoped></style>
