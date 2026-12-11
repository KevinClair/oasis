<script setup lang="ts">
import { watch } from 'vue';
import { useEcharts } from '@/hooks/common/echarts';
import { $t } from '@/locales';

defineOptions({
  name: 'TriggerTrendChart'
});

const props = defineProps<{
  points: Api.Home.TrendPoint[];
}>();

const { domRef, updateOptions } = useEcharts(() => ({
  tooltip: {
    trigger: 'axis',
    axisPointer: {
      type: 'shadow'
    }
  },
  grid: {
    left: '3%',
    right: '4%',
    bottom: '3%',
    top: '8%',
    containLabel: true
  },
  xAxis: {
    type: 'category',
    boundaryGap: true,
    axisLabel: {
      interval: 'auto'
    },
    data: [] as string[]
  },
  yAxis: {
    type: 'value',
    minInterval: 1
  },
  series: [
    {
      name: $t('page.home.todayTriggerCount'),
      type: 'bar',
      barMaxWidth: 22,
      itemStyle: {
        color: '#8e9dff',
        borderRadius: [4, 4, 0, 0]
      },
      data: [] as number[]
    }
  ]
}));

watch(
  () => props.points,
  points => {
    updateOptions(opts => {
      opts.xAxis.data = points.map(point => point.hour);
      opts.series[0].data = points.map(point => point.count);
      return opts;
    });
  },
  { immediate: true }
);
</script>

<template>
  <div ref="domRef" class="h-300px w-full"></div>
</template>

<style scoped></style>
